package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.session.dto.LoginAdminResult;
import com.moduta.account.domain.*;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-03 시민 로그인 */
@Service
@RequiredArgsConstructor
public class LoginCitizen {
    private final JdbcClient jdbc;
    private final AdminCredentials credentials;
    private final LoginAdmin issuer;
    private final ReplaceSession sessions;
    private final PersonalData data;
    private final Clock clock;
    private final TransactionTemplate tx;

    public record Command(String loginId, String password, Boolean isAutoLogin) {
        @Override
        public String toString() {
            return "Login[redacted]";
        }
    }

    public record Result(
            String result,
            @Nullable LoginAdminResult session,
            @Nullable String rephoneProof,
            @Nullable Instant rephoneProofExpiresAt) {
        @Override
        public String toString() {
            return result;
        }
    }

    public Result execute(Command c) {
        if (c.password() == null || c.password().isBlank() || c.password().length() > 64 || c.isAutoLogin() == null)
            throw ACC_INVALID_REQUEST.failure();
        var verified = credentials.verifyCitizen(AccountInputs.login(c.loginId()), c.password());
        var pending = tx.execute(s -> {
            var state = sessions.state(verified, true);
            if (jdbc.sql(
                            "SELECT phone_key IS NOT NULL AND verified_at IS NOT NULL FROM citizen_profile WHERE account_id=?")
                    .param(state.accountId())
                    .query(Boolean.class)
                    .optional()
                    .orElseThrow(ACC_LOGIN_FAILED::failure)) return Optional.<Result>empty();
            var proof = data.randomToken(32);
            var end = clock.instant().plusSeconds(600);
            jdbc.sql(
                            "UPDATE signup_proof SET status='INVALID' WHERE proof_type='REPHONE' AND account_id=? AND status='ISSUED'")
                    .param(state.accountId())
                    .update();
            jdbc.sql(
                            "INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,account_id,expires_at) VALUES (?,'REPHONE','ISSUED',?,?,?)")
                    .params(
                            AccountInputs.digest(proof),
                            AccountInputs.digest(state.accountId() + "/" + state.credentialVersion()),
                            state.accountId(),
                            java.sql.Timestamp.from(end))
                    .update();
            return Optional.of(new Result("PHONE_REQUIRED", null, proof, end));
        });
        return pending.orElseGet(
                () -> new Result("LOGGED_IN", issuer.issue(verified, c.isAutoLogin(), null), null, null));
    }
}
