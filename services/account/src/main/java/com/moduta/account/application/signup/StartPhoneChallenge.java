package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.number.BusinessNumbers;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-01 가입 문자 확인 시작 */
@Service
@RequiredArgsConstructor
public class StartPhoneChallenge {
    private final JdbcClient jdbc;
    private final SignupPhones phones;
    private final Clock clock;
    private final BusinessNumbers numbers;
    private final PersonalData data;
    private final TransactionTemplate tx;

    public record Challenge(
            String verificationId, String receiver, String message, Instant expiresAt, Instant resendAvailableAt) {
        @Override
        public String toString() {
            return "Challenge[redacted]";
        }
    }

    public Challenge execute(String value) {
        var normal = AccountInputs.phone(value);
        return tx.execute(s -> {
            var phone = phones.lock(normal);
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            phones.available(phone, now);
            var start = now.atZone(ZoneId.of("Asia/Seoul"))
                    .toLocalDate()
                    .atStartOfDay(ZoneId.of("Asia/Seoul"))
                    .toInstant();
            if (jdbc.sql(
                            "SELECT count(*) FILTER(WHERE created_at>=?)>=10 OR count(*) FILTER(WHERE created_at>?)>0 FROM phone_challenge WHERE phone_key=? AND purpose='SIGNUP'")
                    .params(Timestamp.from(start), Timestamp.from(now.minusSeconds(60)), phone.key())
                    .query(Boolean.class)
                    .single()) throw ACC_CODE_RESEND_LIMITED.failure();
            jdbc.sql(
                            "UPDATE phone_challenge SET invalidated_at=?,message_cipher=NULL WHERE phone_key=? AND purpose='SIGNUP' AND invalidated_at IS NULL AND used_at IS NULL")
                    .params(Timestamp.from(now), phone.key())
                    .update();
            var id = numbers.next();
            var message = "MoDuTa " + data.randomToken(18);
            var end = now.plusSeconds(300);
            jdbc.sql(
                            "INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,binding_hash,message_cipher,expires_at,created_at) VALUES (?,?,?,'SIGNUP',?,?,?,?)")
                    .params(
                            id,
                            phone.key(),
                            phone.version(),
                            SignupPhones.binding(id, phone),
                            data.seal("phone_challenge", id, "message_cipher", message),
                            Timestamp.from(end),
                            Timestamp.from(now))
                    .update();
            return new Challenge(id, "1666-3538", message, end, now.plusSeconds(60));
        });
    }
}
