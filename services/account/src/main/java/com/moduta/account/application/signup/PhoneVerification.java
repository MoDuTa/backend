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

    public Result execute(String value, String id) {
        String normal = AccountInputs.phone(value);
        if (id == null || !id.matches("[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}"))
            throw ACC_INVALID_REQUEST.failure();
        var message = tx.execute(s -> {
            var phone = phones.lock(normal);
            // 제출 번호·가입 흐름이 다를 때만 실패 횟수를 올린다. 문자 미도착은 소진하지 않는다.
            int mismatched = jdbc.sql("""
                    UPDATE phone_challenge SET attempt_count=attempt_count+1,
                        invalidated_at=CASE WHEN attempt_count=4 THEN clock_timestamp() ELSE invalidated_at END,
                        message_cipher=CASE WHEN attempt_count=4 THEN NULL ELSE message_cipher END
                    WHERE challenge_id=? AND purpose='SIGNUP' AND (phone_key<>? OR binding_hash<>?)
                        AND used_at IS NULL AND invalidated_at IS NULL AND attempt_count<5 AND expires_at>clock_timestamp()
                    """)
                    .params(id, phone.key(), SignupPhones.binding(id, phone))
                    .update();
            if (mismatched > 0) return java.util.Optional.<String>empty();
            return jdbc.sql(
                            "SELECT message_cipher FROM phone_challenge WHERE challenge_id=? AND phone_key=? AND purpose='SIGNUP' AND binding_hash=? AND used_at IS NULL AND invalidated_at IS NULL AND attempt_count<5 AND expires_at>clock_timestamp()")
                    .params(id, phone.key(), SignupPhones.binding(id, phone))
                    .query((r, n) -> data.open("phone_challenge", id, "message_cipher", r.getBytes(1)))
                    .optional();
        });
        if (message.isEmpty()) return new Result("CODE_UNUSABLE", null, null, null, null);
        if (!octomo.arrived(normal, message.get())) return new Result("PENDING", null, null, null, null);
        return tx.execute(s -> {
            var phone = phones.lock(normal);
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            int count = jdbc.sql(
                            "UPDATE phone_challenge SET used_at=?,verified_at=?,message_cipher=NULL WHERE challenge_id=? AND phone_key=? AND purpose='SIGNUP' AND binding_hash=? AND used_at IS NULL AND invalidated_at IS NULL AND attempt_count<5 AND expires_at>clock_timestamp()")
                    .params(Timestamp.from(now), Timestamp.from(now), id, phone.key(), SignupPhones.binding(id, phone))
                    .update();
            if (count == 0) return new Result("CODE_UNUSABLE", null, null, null, null);
            jdbc.sql(
                            "UPDATE signup_proof SET status='INVALID' WHERE subject_key=? AND proof_type='PHONE' AND status='ISSUED'")
                    .param(phone.key())
                    .update();
            String token = data.randomToken(32), flow = numbers.next();
            var end = now.plusSeconds(1800);
            jdbc.sql(
                            "INSERT INTO signup_proof(proof_hash,proof_type,status,subject_key,flow_id,expires_at) VALUES (?,'PHONE','ISSUED',?,?,?)")
                    .params(AccountInputs.digest(token), phone.key(), flow, Timestamp.from(end))
                    .update();
            return new Result("VERIFIED", token, end, flow, null);
        });
    }
}
