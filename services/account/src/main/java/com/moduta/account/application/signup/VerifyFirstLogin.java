package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-30 이관 회원 첫 로그인. 미도착은 재시도하고 문자 일치 후 본인 대조는 한 번만 한다. */
@Service
@RequiredArgsConstructor
public class VerifyFirstLogin {
    private final JdbcClient jdbc;
    private final SignupPhones phones;
    private final CheckLookupPhone check;
    private final FirstLoginProofs proofs;
    private final Clock clock;
    private final TransactionTemplate tx;

    public record Command(String phone, String verificationId, String name, String birthDate) {
        @Override
        public String toString() {
            return "Command[redacted]";
        }
    }

    public record Result(
            String result,
            @Nullable String firstLoginProof,
            @Nullable Instant firstLoginProofExpiresAt,
            @Nullable String flowId,
            @Nullable Integer remainingAttempts,
            @Nullable String nextStep) {
        @Override
        public String toString() {
            return result;
        }
    }

    public Result execute(Command command) {
        String phone = AccountInputs.phone(command.phone());
        String id = CheckLookupPhone.requestId(command.verificationId());
        AccountInputs.identityName(command.name());
        var input = new FirstLoginProofs.Identity(
                phone, command.name().strip(), SignupCitizen.signupBirthDate(command.birthDate(), clock.instant()));
        try {
            var status = check.firstLogin(id).result();
            if (!status.equals("VERIFIED")) return new Result(status, null, null, null, null, null);
        } catch (BusinessException e) {
            if (e.getErrorCode() != ACC_CODE_NOT_VERIFIED) throw e;
            return unusable();
        }
        var issued = tx.execute(s -> {
            var key = phones.lock(phone);
            record Owner(String user, String status, long version) {}
            var owner = jdbc.sql("""
                SELECT a.account_id,a.status,a.credential_version FROM account a JOIN citizen_profile p USING(account_id)
                WHERE p.phone_key=? AND a.role_code='CITIZEN' AND a.status IN ('FIRST_LOGIN','ACTIVE') FOR UPDATE OF a,p
                """)
                    .param(key.key())
                    .query((r, n) -> new Owner(r.getString(1), r.getString(2), r.getLong(3)))
                    .optional();
            record Challenge(String key, long version, String binding, String user, long credentials) {}
            var challenge = jdbc.sql("""
                UPDATE phone_challenge SET used_at=clock_timestamp() WHERE challenge_id=? AND purpose='FIRST_LOGIN'
                 AND verified_at IS NOT NULL AND invalidated_at IS NULL AND used_at IS NULL AND expires_at>clock_timestamp()
                RETURNING phone_key,phone_key_version,binding_hash,account_id,credential_version
                """)
                    .param(id)
                    .query((r, n) ->
                            new Challenge(r.getString(1), r.getLong(2), r.getString(3), r.getString(4), r.getLong(5)))
                    .optional();
            if (challenge.isEmpty()) return Optional.<FirstLoginProofs.Issued>empty();
            var row = challenge.get();
            if (!phones.atVersion(phone, row.version()).key().equals(row.key())
                    || !AccountInputs.digest("FIRST_LOGIN/" + id + "/" + row.key())
                            .equals(row.binding())) return Optional.<FirstLoginProofs.Issued>empty();
            if (owner.isEmpty()
                    || !owner.get().user().equals(row.user())
                    || owner.get().version() != row.credentials())
                return Optional.of(FirstLoginProofs.Issued.denied(ACC_FIRST_LOGIN_UNAVAILABLE));
            if (owner.get().status().equals("ACTIVE"))
                return Optional.of(new FirstLoginProofs.Issued(null, null, null, null, "LOGIN"));
            return Optional.of(proofs.issue(owner.get().user(), input));
        });
        if (issued.isEmpty()) return unusable();
        var value = issued.get();
        if (value.failure() != null) throw value.failure().failure();
        return new Result("VERIFIED", value.token(), value.expires(), value.flow(), null, value.next());
    }

    private Result unusable() {
        return new Result("CODE_UNUSABLE", null, null, null, null, null);
    }
}
