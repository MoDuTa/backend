package com.moduta.account.application.signup;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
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
    private static final Duration CHALLENGE_LIFETIME = Duration.ofMinutes(5);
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

    public static final class ResendLimitedException extends BusinessException {
        private final long retryAfterSeconds;

        ResendLimitedException(Duration remaining) {
            super(ACC_CODE_RESEND_LIMITED);
            retryAfterSeconds = remaining.getSeconds() + (remaining.getNano() == 0 ? 0 : 1);
        }

        public long retryAfterSeconds() {
            return retryAfterSeconds;
        }
    }

    private record Window(int today, Instant next) {}

    public Challenge execute(String value) {
        var normal = AccountInputs.phone(value);
        return tx.execute(s -> {
            var phone = phones.lock(normal);
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            phones.available(phone, now);
            var zone = ZoneId.of("Asia/Seoul");
            var today = now.atZone(zone).toLocalDate();
            var start = today.atStartOfDay(zone).toInstant();
            var midnight = today.plusDays(1).atStartOfDay(zone).toInstant();
            // 자정 직전 발급 건도 60초가 지나기 전까지는 재요청을 막는다.
            var minuteAgo = now.minusSeconds(60);
            var since = minuteAgo.isBefore(start) ? minuteAgo : start;
            // 자정 직후에는 한도 집계에서 빠진 전날 문자도 아직 유효할 수 있다.
            var oldestChallenge = now.minus(CHALLENGE_LIFETIME);
            var keys = phones.keysSince(normal, phone, since.isBefore(oldestChallenge) ? since : oldestChallenge);
            var window = jdbc.sql("""
                    SELECT count(*) FILTER (WHERE created_at >= :start),
                           coalesce(max(created_at) + interval '60 seconds', cast(:now as timestamptz))
                    FROM phone_challenge WHERE phone_key IN (:keys) AND purpose='SIGNUP' AND created_at>=:since
                    """)
                    .param("start", Timestamp.from(start))
                    .param("now", Timestamp.from(now))
                    .param("keys", keys)
                    .param("since", Timestamp.from(since))
                    .query((r, n) -> new Window(r.getInt(1), r.getTimestamp(2).toInstant()))
                    .single();
            var next = window.today() >= 10 && midnight.isAfter(window.next()) ? midnight : window.next();
            if (now.isBefore(next)) throw new ResendLimitedException(Duration.between(now, next));
            jdbc.sql(
                            "UPDATE phone_challenge SET invalidated_at=:now,message_cipher=NULL WHERE phone_key IN (:keys) AND purpose='SIGNUP' AND invalidated_at IS NULL AND used_at IS NULL")
                    .param("keys", keys)
                    .param("now", Timestamp.from(now))
                    .update();
            var id = numbers.next();
            var message = "MoDuTa " + data.randomToken(18);
            var end = now.plus(CHALLENGE_LIFETIME);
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
            var resendAt = now.plusSeconds(60);
            if (window.today() == 9 && midnight.isAfter(resendAt)) resendAt = midnight;
            return new Challenge(id, "1666-3538", message, end, resendAt);
        });
    }
}
