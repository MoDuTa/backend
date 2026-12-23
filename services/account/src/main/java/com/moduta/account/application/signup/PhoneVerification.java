package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.account.infra.client.OctomoClient;
import com.moduta.common.core.number.BusinessNumbers;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-01 시민 전화번호 회원가입. Octomo 응답 뒤 같은 요청이 여전히 유효할 때만 소비한다. */
@Service
@RequiredArgsConstructor
public class PhoneVerification {
    private final JdbcClient jdbc;
    private final SignupPhones phones;
    private final Clock clock;
    private final BusinessNumbers numbers;
    private final PersonalData data;
    private final OctomoClient octomo;
    private final TransactionTemplate tx;

    public record Result(
            String result,
            @Nullable String signupProof,
            @Nullable Instant signupProofExpiresAt,
            @Nullable String flowId,
            @Nullable Integer remainingAttempts) {
        @Override
        public String toString() {
            return result;
        }
    }

    private record Challenge(long version, String key, String binding, byte[] cipher) {
        @Override
        public String toString() {
            return "Challenge[redacted]";
        }
    }

    private record VerifiedRequest(SignupPhones.Phone issued, String message) {
        @Override
        public String toString() {
            return "VerifiedRequest[redacted]";
        }
    }

    public Result execute(String value, String id) {
        String normal = AccountInputs.phone(value);
        if (id == null || !id.matches("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}"))
            throw ACC_INVALID_REQUEST.failure();
        var request = tx.execute(s -> {
            phones.lock(normal);
            var challenge = jdbc.sql("""
                    SELECT phone_key_version,phone_key,binding_hash,message_cipher FROM phone_challenge
                    WHERE challenge_id=? AND purpose='SIGNUP' AND used_at IS NULL AND invalidated_at IS NULL
                    AND attempt_count<5 AND expires_at>clock_timestamp() FOR UPDATE
                    """)
                    .param(id)
                    .query((r, n) -> new Challenge(r.getLong(1), r.getString(2), r.getString(3), r.getBytes(4)))
                    .optional()
                    .orElse(null);
            if (challenge == null) return java.util.Optional.<VerifiedRequest>empty();
            var issued = phones.atVersion(normal, challenge.version());
            // 발급 당시의 번호·흐름이 다를 때만 횟수를 올린다. 5회째에는 DB 트리거가 무효화한다.
            if (!issued.key().equals(challenge.key())
                    || !SignupPhones.binding(id, issued).equals(challenge.binding())) {
                jdbc.sql("UPDATE phone_challenge SET attempt_count=attempt_count+1 WHERE challenge_id=?")
                        .param(id)
                        .update();
                return java.util.Optional.<VerifiedRequest>empty();
            }
            return java.util.Optional.of(new VerifiedRequest(
                    issued, data.open("phone_challenge", id, "message_cipher", challenge.cipher())));
        });
        if (request.isEmpty()) return new Result("CODE_UNUSABLE", null, null, null, null);
        var issued = request.get().issued();
        if (!octomo.arrived(normal, request.get().message())) return new Result("PENDING", null, null, null, null);
        return tx.execute(s -> {
            var phone = phones.lock(normal);
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            int count = jdbc.sql(
                            "UPDATE phone_challenge SET used_at=?,verified_at=?,message_cipher=NULL WHERE challenge_id=? AND phone_key_version=? AND phone_key=? AND purpose='SIGNUP' AND binding_hash=? AND used_at IS NULL AND invalidated_at IS NULL AND attempt_count<5 AND expires_at>clock_timestamp()")
                    .params(
                            Timestamp.from(now),
                            Timestamp.from(now),
                            id,
                            issued.version(),
                            issued.key(),
                            SignupPhones.binding(id, issued))
                    .update();
            if (count == 0) return new Result("CODE_UNUSABLE", null, null, null, null);
            jdbc.sql(
                            "UPDATE signup_proof SET status='INVALID' WHERE subject_key IN (:keys) AND proof_type='PHONE' AND status='ISSUED'")
                    .param("keys", phones.keysSince(normal, phone, now.minusSeconds(1800 + 300)))
                    .update();
            String token = data.randomToken(32), flow = numbers.next();
            var end = now.plusSeconds(1800);
            var hash = AccountInputs.digest(token);
            var reference = data.seal("signup_proof", hash, "identity_cipher", Long.toString(phone.version()));
            jdbc.sql(
                            "INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,identity_cipher,flow_id,expires_at) VALUES (?,'PHONE','ISSUED',?,?,?,?)")
                    .params(hash, phone.key(), reference, flow, Timestamp.from(end))
                    .update();
            return new Result("VERIFIED", token, end, flow, null);
        });
    }
}
