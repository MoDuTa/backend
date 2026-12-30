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

/** F-ACC-01 가입 문자 확인 시작, F-ACC-06 시민 비밀번호 재설정, F-ACC-30 이관 회원 첫 로그인, F-ACC-36 시민 아이디 찾기 문자 발급 */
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

    enum Purpose {
        SIGNUP,
        RESET,
        FIRST_LOGIN,
        FIND_ID
    }

    private record Subject(String accountId, long version, long state) {}

    static String resetBinding(String id, String key, String account, long version, long state) {
        return AccountInputs.digest("RESET/" + id + "/" + key + "/" + account + "/" + version + "/" + state);
    }

    public Challenge execute(String value) {
        return issue(value, Purpose.SIGNUP);
    }

    Challenge issue(String value, Purpose purpose) {
        var normal = AccountInputs.phone(value);
        return tx.execute(s -> {
            var phone = phones.lock(normal);
            var now = clock.instant().truncatedTo(java.time.temporal.ChronoUnit.MICROS);
            if (purpose == Purpose.SIGNUP) phones.available(phone, now);
            var zone = ZoneId.of("Asia/Seoul");
            var today = now.atZone(zone).toLocalDate();
            var start = today.atStartOfDay(zone).toInstant();
            var midnight = today.plusDays(1).atStartOfDay(zone).toInstant();
            // 자정 직전 발급 건도 60초가 지나기 전까지는 재요청을 막는다.
            var minuteAgo = now.minusSeconds(60);
            var since = minuteAgo.isBefore(start) ? minuteAgo : start;
            // 자정 직후에는 한도 집계에서 빠진 전날 문자도 아직 유효할 수 있다.
            var oldestChallenge = now.minus(CHALLENGE_LIFETIME);
            var keys = phones.challengeKeys(
                    normal,
                    phone,
                    since.isBefore(oldestChallenge) ? since : oldestChallenge,
                    purpose.name(),
                    java.util.Set.of());
            var window = jdbc.sql("""
                    SELECT count(*) FILTER (WHERE created_at >= :start),
                           coalesce(max(created_at) + interval '60 seconds', cast(:now as timestamptz))
                    FROM phone_challenge WHERE phone_key IN (:keys) AND purpose=:purpose AND created_at>=:since
                    """)
                    .param("purpose", purpose.name())
                    .param("start", Timestamp.from(start))
                    .param("now", Timestamp.from(now))
                    .param("keys", keys)
                    .param("since", Timestamp.from(since))
                    .query((r, n) -> new Window(r.getInt(1), r.getTimestamp(2).toInstant()))
                    .single();
            var next = window.today() >= 10 && midnight.isAfter(window.next()) ? midnight : window.next();
            if (now.isBefore(next)) throw new ResendLimitedException(Duration.between(now, next));
            // F-ACC-07과 같이 계정을 먼저 잠그고 이전 인증을 무효화한다.
            // 가입 처리 중인 임시 계정은 정리될 수 있으므로 FK를 남기지 않는다.
            var subject = purpose != Purpose.SIGNUP
                    ? jdbc.sql("""
                    SELECT a.account_id,a.credential_version,a.state_version FROM account a JOIN citizen_profile p USING(account_id)
                    WHERE p.phone_key=? AND a.role_code='CITIZEN'
                      AND ((? IN ('FIND_ID','FIRST_LOGIN') AND a.status IN ('ACTIVE','FIRST_LOGIN'))
                        OR (?='RESET' AND a.status='ACTIVE' AND p.verified_at IS NOT NULL
                            AND a.login_id IS NOT NULL AND a.password_hash IS NOT NULL))
                    FOR UPDATE OF a,p
                    """)
                            .params(phone.key(), purpose.name(), purpose.name())
                            .query((r, n) -> new Subject(r.getString(1), r.getLong(2), r.getLong(3)))
                            .optional()
                            .orElse(null)
                    : null;
            jdbc.sql(
                            "UPDATE phone_challenge SET invalidated_at=:now,message_cipher=NULL WHERE phone_key IN (:keys) AND purpose=:purpose AND invalidated_at IS NULL AND used_at IS NULL")
                    .param("purpose", purpose.name())
                    .param("keys", keys)
                    .param("now", Timestamp.from(now))
                    .update();
            var id = numbers.next();
            var message = "MoDuTa " + data.randomToken(18);
            var end = now.plus(CHALLENGE_LIFETIME);
            jdbc.sql(
                            "INSERT INTO phone_challenge(challenge_id,phone_key,phone_key_version,purpose,account_id,credential_version,binding_hash,message_cipher,expires_at,created_at) VALUES (?,?,?,?,?,?,?,?,?,?)")
                    .param(id)
                    .param(phone.key())
                    .param(phone.version())
                    .param(purpose.name())
                    .param(subject == null ? null : subject.accountId())
                    .param(subject == null ? null : subject.version())
                    .param(
                            purpose == Purpose.RESET && subject != null
                                    ? resetBinding(
                                            id, phone.key(), subject.accountId(), subject.version(), subject.state())
                                    : AccountInputs.digest(purpose.name() + "/" + id + "/" + phone.key()))
                    .param(data.seal(
                            "phone_challenge",
                            id,
                            "message_cipher",
                            purpose != Purpose.SIGNUP ? normal + "\n" + message : message))
                    .param(Timestamp.from(end))
                    .param(Timestamp.from(now))
                    .update();
            var resendAt = now.plusSeconds(60);
            if (window.today() == 9 && midnight.isAfter(resendAt)) resendAt = midnight;
            return new Challenge(id, "1666-3538", message, end, resendAt);
        });
    }
}
