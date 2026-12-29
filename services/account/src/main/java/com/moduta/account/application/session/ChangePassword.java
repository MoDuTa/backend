package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.application.session.dto.LoginAdminResult;
import com.moduta.account.domain.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.web.user.CurrentUser;
import java.time.Clock;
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
    private final Clock clock;
    private final SessionStore store;
    private final SessionTermination termination;
    private final LoginAdmin issuer;
    private final LoginAudit audit;
    private final Outbox outbox;
    private final TransactionTemplate tx;

    public record Command(String currentPassword, String newPassword) {
        @Override
        public String toString() {
            return "Change[redacted]";
        }
    }

    public record Result(String result, @Nullable LoginAdminResult session) {}

    record Changed(String tenantId, String accountId, Instant changedAt) {}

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
        if (before.changeRequired()) {
            if (user.sessionVersion() == null
                    || user.sessionId() == null
                    || !"VALID"
                            .equals(before.check(user.sessionId(), user.sessionVersion(), clock.instant())
                                    .result())) throw ACC_CREDENTIAL_CHANGED.failure();
            if (before.logoutOnly()) throw ACC_LOGOUT_ONLY.failure();
            if (!termination.prepare(before)) throw ACC_SESSION_SYNC_FAILED.failure();
        }
        tx.executeWithoutResult(s -> {
            // 재발급 후에도 해당 지자체에서 처음 만든 통지와 재시도 횟수를 유지한다.
            boolean notifyTenant = before.changeRequired()
                    && "TENANT_MASTER".equals(before.roleCode())
                    && jdbc.sql("""
                        SELECT NOT is_ready_confirmed AND ended_at IS NULL
                          AND pending_work->>'masterAccountId' IS NULL AND pending_work->>'ready' IS NULL
                        FROM tenant_followup WHERE tenant_id=? FOR UPDATE
                        """)
                            .param(before.tenantId())
                            .query(Boolean.class)
                            .single();
            var state = store.find(id, true).orElseThrow(ACC_CREDENTIAL_CHANGED::failure);
            var now = clock.instant();
            if (state.credentialVersion() != before.credentialVersion()
                    || user.sessionVersion() == null
                    || user.sessionId() == null
                    || !"VALID"
                            .equals(state.check(user.sessionId(), user.sessionVersion(), now)
                                    .result())) throw ACC_CREDENTIAL_CHANGED.failure();
            if (state.logoutOnly()) throw ACC_LOGOUT_ONLY.failure();
            // 같은 세션이라도 비밀번호 검증 중 탈퇴·중지·준비 확인 대기로 권한이 바뀔 수 있다.
            var type = state.type();
            if (!"NORMAL".equals(type) && !"FIRST_CHANGE_RESTRICTED".equals(type))
                throw ACC_CREDENTIAL_CHANGED.failure();
            if (state.changeRequired()
                    && (state.temporaryExpiresAt() == null || !now.isBefore(state.temporaryExpiresAt())))
                throw ACC_TEMP_PASSWORD_EXPIRED.failure();
            if (state.changeRequired() != before.changeRequired()) throw ACC_CREDENTIAL_CHANGED.failure();
            if (state.changeRequired()) {
                if (state.recordNo() != before.recordNo()) throw ACC_CREDENTIAL_CHANGED.failure();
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
            if (notifyTenant) {
                var tenant = Objects.requireNonNull(state.tenantId());
                var event = OutboxEvent.of(
                                new EventType<>("EV-ACC-07", 1, Changed.class),
                                "tenant-master-password-changed",
                                tenant,
                                new Changed(tenant, id, now))
                        .withTenant(new TenantId(tenant))
                        .withOccurredAt(now);
                var eventId = outbox.add(event);
                // 공통 아웃박스 보존 기간이 지나도 준비 대기 중에는 원래 봉투를 재전송할 수 있어야 한다.
                jdbc.sql("""
                    UPDATE tenant_followup f SET pending_work=coalesce(f.pending_work,'{}'::jsonb)||
                        jsonb_build_object('masterAccountId',?::text,'changedAt',o.occurred_at,
                           'eventId',o.event_id,'topic',o.topic,'payload',o.payload,'attempts',0)
                    FROM outbox_event o WHERE o.event_id=? AND f.tenant_id=? AND o.tenant_id=f.tenant_id
                      AND NOT f.is_ready_confirmed AND f.ended_at IS NULL
                    """).params(id, eventId, tenant).update();
            }
            audit.changed("PASSWORD_CHANGED", id, state.roleCode(), id, state.tenantId(), now);
        });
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
}
