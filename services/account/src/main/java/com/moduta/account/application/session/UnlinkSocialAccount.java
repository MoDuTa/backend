package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.Passwords;
import com.moduta.common.web.user.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-27 시민 소셜 계정 연결 A2. 비밀번호 대조 중에는 행 잠금을 잡지 않는다. */
@Service
@RequiredArgsConstructor
public class UnlinkSocialAccount {
    private final JdbcClient jdbc;
    private final Passwords passwords;
    private final TransactionTemplate tx;
    private final SocialAccounts accounts;
    private final SocialTickets tickets;

    public record Command(String provider, String currentPassword) {
        @Override
        public String toString() {
            return "Unlink[redacted]";
        }
    }

    private record Credential(String hash, long version) {
        @Override
        public String toString() {
            return "Credential[redacted]";
        }
    }

    public record Result(String result, String provider) {}

    public Result execute(CurrentUser user, Command command) {
        String provider = command.provider();
        String id = user.userId();
        SocialAccounts.provider(provider);
        if (command.currentPassword() == null
                || command.currentPassword().isBlank()
                || command.currentPassword().length() > 64) throw ACC_INVALID_REQUEST.failure();
        var before = jdbc.sql(
                        "SELECT password_hash,credential_version FROM account WHERE account_id=? AND password_hash IS NOT NULL")
                .param(id)
                .query((r, n) -> new Credential(r.getString(1), r.getLong(2)))
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_ACTIVE::failure);
        if (!passwords.matches(command.currentPassword(), before.hash())) throw ACC_PASSWORD_MISMATCH.failure();
        return tx.execute(s -> {
            if (accounts.lock(user, true).credentialVersion() != before.version())
                throw ACC_ACCOUNT_NOT_ACTIVE.failure();
            var link = accounts.link(id, provider);
            if (link.isEmpty()) return new Result("ALREADY_UNLINKED", provider);
            jdbc.sql("DELETE FROM social_link WHERE account_id=? AND provider=?")
                    .params(id, provider)
                    .update();
            tickets.revoke(id, provider, link.get().subject());
            accounts.changed(id, "SOCIAL_UNLINKED");
            return new Result("UNLINKED", provider);
        });
    }
}
