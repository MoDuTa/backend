package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.account.domain.*;
import com.moduta.common.web.user.CurrentUser;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-32 시민 전화번호 변경, F-ACC-34 복구 코드 재발급 · 기존 수단 재인증(API-ACC-86) */
@Service
@RequiredArgsConstructor
public class ReauthenticateCitizen {
    private final JdbcClient jdbc;
    private final Passwords passwords;
    private final TransactionTemplate tx;
    private final SocialAccounts accounts;
    private final SecurityTickets tickets;

    public record Command(
            String purpose,
            @Nullable String currentPassword,
            @Nullable String socialProof) {
        @Override
        public String toString() {
            return "Reauthentication[redacted]";
        }
    }

    public record Result(String reauthProof, Instant expiresAt) {
        @Override
        public String toString() {
            return "Proof[redacted]";
        }
    }

    public Result execute(CurrentUser user, Command command) {
        SecurityTickets.validatePurpose(command.purpose(), false);
        String password = command.currentPassword(), social = command.socialProof();
        if ((password == null) == (social == null) || (social != null && social.isBlank()))
            throw ACC_INVALID_REQUEST.failure();
        CheckedPassword checked = password == null ? null : verify(user, password);
        return tx.execute(s -> {
            var account = accounts.lock(user, true);
            long version = account.credentialVersion();
            if (!"CITIZEN".equals(account.roleCode()) || (checked != null && checked.version() != version))
                throw ACC_ACCOUNT_NOT_ACTIVE.failure();
            if (checked != null && !checked.matches()) throw ACC_CODE_NOT_VERIFIED.failure();
            var source = social == null ? null : tickets.consume("SOCIAL", social, command.purpose(), user, version);
            var proof = tickets.issue(command.purpose(), user.userId(), version, user.sessionId(), source);
            return new Result(proof.value(), proof.expiresAt());
        });
    }

    private record CheckedPassword(long version, boolean matches) {}

    private CheckedPassword verify(CurrentUser user, String password) {
        if (password.isBlank() || password.length() > 64) throw ACC_INVALID_REQUEST.failure();
        // 오래된 세션에서 비밀번호 일치 여부를 알아낼 수 없게 대조 전후에 기한을 검사한다.
        accounts.requireRecentSession(user);
        String account = user.userId();
        var before = jdbc.sql("""
            SELECT password_hash,credential_version FROM account
            WHERE account_id=? AND role_code='CITIZEN' AND password_hash IS NOT NULL
            """)
                .param(account)
                .query((r, n) -> new SessionStore.Credential(account, r.getString(1), r.getLong(2)))
                .optional()
                .orElseThrow(ACC_CODE_NOT_VERIFIED::failure);
        return new CheckedPassword(before.version(), passwords.matches(password, before.hash()));
    }
}
