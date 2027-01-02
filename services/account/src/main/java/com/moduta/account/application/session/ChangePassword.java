package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.dto.LoginAdminResult;
import com.moduta.account.application.staff.MasterPasswordNotice;
import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-07 비밀번호 변경. 최초 변경 확정 후 새 세션 발급이 실패해도 자격 변경은 유지한다. */
@Service
@RequiredArgsConstructor
public class ChangePassword {
    private final JdbcClient jdbc;
    private final Passwords passwords;
    private final DatabaseTime time;
    private final SessionStore store;
    private final SessionTermination termination;
    private final LoginAdmin issuer;
    private final LoginAudit audit;
    private final MasterPasswordNotice notices;
    private final TransactionTemplate tx;

    public record Command(String currentPassword, String newPassword) {
        @Override
        public String toString() {
            return "Change[redacted]";
        }
    }

    public record Result(String result, @Nullable LoginAdminResult session) {}

    public Result execute(CurrentUser user, Command c) {
        if (c.currentPassword() == null
                || c.currentPassword().isBlank()
                || c.currentPassword().length() > 64
                || c.newPassword() == null) throw ACC_INVALID_REQUEST.failure();
        var id = user.userId();
        var before = store.find(id, false).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
        var credentials = jdbc.sql(
                        "SELECT login_id,password_hash FROM account WHERE account_id=? AND password_hash IS NOT NULL")
                .param(id)
                .query((r, n) -> List.of(r.getString(1), r.getString(2)))
                .optional()
                .orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
        if (!passwords.matches(c.currentPassword(), credentials.get(1))) throw ACC_PASSWORD_MISMATCH.failure();
        if (c.currentPassword().equals(c.newPassword()) || credentials.get(0).equalsIgnoreCase(c.newPassword()))
            throw ACC_PASSWORD_SAME.failure();
        AccountInputs.password(c.newPassword());
        var hash = passwords.hash(c.newPassword());
        change(user, before, hash);
        if (!before.changeRequired()) return new Result("CHANGED", null);
        try {
            return new Result(
                    "CHANGED",
                    issuer.issue(
                            new SessionStore.Credential(id, hash, before.credentialVersion() + 1),
                            false,
                            before.sessionVersion() + 1));
        } catch (BusinessException | org.springframework.dao.DataAccessException | TransactionException failure) {
            return new Result("CHANGED_LOGIN_REQUIRED", null);
        }
    }

    private void change(CurrentUser user, SessionState before, String hash) {
        var candidate = before;
        if (before.changeRequired()) validate(user, before, before, time.now());
        for (int attempt = 0; attempt < 3; attempt++) {
            long recordNo = candidate.recordNo();
            if (!before.changeRequired() || termination.prepare(candidate)) {
                if (Boolean.TRUE.equals(tx.execute(s -> save(user, before, recordNo, hash)))) return;
            }
            // B.1 세션 복구로 순번만 올랐다면 잠금을 풀고 새 순번으로 다시 준비한다.
            candidate = store.find(before.accountId(), false).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
            validate(user, before, candidate, time.now());
            if (candidate.recordNo() <= recordNo) break;
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private boolean save(CurrentUser user, SessionState before, long recordNo, String hash) {
        var id = before.accountId();
        boolean masterChange = before.changeRequired() && "TENANT_MASTER".equals(before.roleCode());
        if (masterChange) {
            jdbc.sql("SELECT tenant_id FROM tenant_followup WHERE tenant_id=? FOR UPDATE")
                    .param(before.tenantId())
                    .query(String.class)
                    .single();
        }
        var state = store.find(id, true).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
        var now = time.now();
        validate(user, before, state, now);
        if (state.changeRequired()) {
            if (state.recordNo() != recordNo) return false;
            termination.endPrepared(state, now, "FIRST_CHANGE");
        }
        jdbc.sql(
                        "UPDATE account SET password_hash=?,credential_version=credential_version+1,is_change_required=false,temporary_expires_at=NULL WHERE account_id=?")
                .params(hash, id)
                .update();
        if ("CITIZEN".equals(state.roleCode()))
            jdbc.sql(
                            "UPDATE phone_challenge SET invalidated_at=clock_timestamp(),message_cipher=NULL WHERE account_id=? AND purpose='RESET' AND used_at IS NULL AND invalidated_at IS NULL")
                    .param(id)
                    .update();
        if (masterChange) notices.changed(Objects.requireNonNull(state.tenantId()), id, now);
        audit.changed("PASSWORD_CHANGED", id, state.roleCode(), id, state.tenantId(), now);
        return true;
    }

    private static void validate(CurrentUser user, SessionState before, SessionState state, Instant now) {
        if (state.credentialVersion() != before.credentialVersion()
                || user.sessionVersion() == null
                || user.sessionId() == null
                || !"VALID"
                        .equals(state.check(user.sessionId(), user.sessionVersion(), now)
                                .result())) throw ACC_CREDENTIAL_CHANGED.failure();
        if (state.logoutOnly()) throw ACC_LOGOUT_ONLY.failure();
        // 같은 세션이라도 비밀번호 검증 중 탈퇴·중지·준비 확인 대기로 권한이 바뀔 수 있다.
        var type = state.type();
        if (!"NORMAL".equals(type) && !"FIRST_CHANGE_RESTRICTED".equals(type)) throw ACC_CREDENTIAL_CHANGED.failure();
        if (state.changeRequired() && (state.temporaryExpiresAt() == null || !now.isBefore(state.temporaryExpiresAt())))
            throw ACC_TEMP_PASSWORD_EXPIRED.failure();
        if (state.changeRequired() != before.changeRequired()) throw ACC_CREDENTIAL_CHANGED.failure();
    }
}
