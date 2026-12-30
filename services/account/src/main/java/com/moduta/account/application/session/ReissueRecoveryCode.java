package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.RecoveryCodes;
import com.moduta.common.core.idempotency.IdempotencyKey;
import com.moduta.common.persistence.idempotency.*;
import com.moduta.common.web.user.CurrentUser;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-34 복구 코드 재발급(API-ACC-84) */
@Service
@RequiredArgsConstructor
public class ReissueRecoveryCode {
    private final IdempotentExecutor idem;
    private final SocialAccounts accounts;
    private final SecurityTickets tickets;
    private final RecoveryCodes codes;
    private final JdbcClient jdbc;

    public record Command(String reauthProof) {
        @Override
        public String toString() {
            return "Reissue[redacted]";
        }
    }

    public record Result(String result, @Nullable String recoveryCode) {
        @Override
        public String toString() {
            return "RecoveryCode[redacted]";
        }
    }

    public Result execute(CurrentUser user, IdempotencyKey key, Command command) {
        if (command.reauthProof() == null || command.reauthProof().isBlank()) throw ACC_INVALID_REQUEST.failure();
        // 최초 실행의 응답만 원문을 받는다. 멱등 저장소에는 성공 여부만 넘긴다.
        var first = new AtomicReference<String>();
        idem.execute("API-ACC-84", key, command, () -> {
            var account = accounts.lock(user, true);
            if (!"CITIZEN".equals(account.roleCode())) throw ACC_ACCOUNT_NOT_ACTIVE.failure();
            tickets.consume("REAUTH", command.reauthProof(), "REISSUE", user, account.credentialVersion());
            jdbc.sql("DELETE FROM security_ticket WHERE account_id=? AND purpose='REISSUE'")
                    .param(user.userId())
                    .update();
            codes.revoke(user.userId());
            String code = codes.issue(user.userId());
            accounts.changed(user.userId(), "RECOVERY_CODE_REISSUED");
            first.set(code);
            return IdempotentResponse.confirmed(200, new Result("REISSUED", null));
        });
        return new Result("REISSUED", first.get());
    }
}
