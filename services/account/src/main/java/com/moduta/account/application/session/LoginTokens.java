package com.moduta.account.application.session;

import com.moduta.account.domain.SessionState;
import com.moduta.account.domain.SessionStore;
import com.moduta.common.core.number.BusinessNumbers;
import java.security.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-ACC-03 로그인. 세션에는 재발급 토큰의 해시만 저장한다. */
@Component
@RequiredArgsConstructor
public class LoginTokens {
    private final BusinessNumbers numbers;
    private final SigningKeys keys;
    private final SecureRandom random = new SecureRandom();

    record Issued(SessionStore.Replacement session, String access, String refresh, Instant accessExpiry) {
        @Override
        public String toString() {
            return "Issued[redacted]";
        }
    }

    Issued issue(SessionState before, boolean autoLogin, Instant started) {
        Instant now = started.truncatedTo(ChronoUnit.SECONDS);
        Instant accessExpiry = now.plus(Duration.ofMinutes(30));
        String sid = numbers.next(), refresh = "rt_" + randomToken();
        String access = keys.sign(before.accountId(), sid, before.sessionVersion() + 1, now, accessExpiry);
        return new Issued(
                new SessionStore.Replacement(
                        sid,
                        com.moduta.account.domain.AccountInputs.digest(refresh),
                        started,
                        started.plus(Duration.ofDays(autoLogin ? 14 : 1))),
                access,
                refresh,
                accessExpiry);
    }

    record Refreshed(
            String accessToken,
            String refreshToken,
            Instant accessExpiresAt,
            Instant sessionAbsoluteExpiresAt,
            String sessionType) {
        @Override
        public String toString() {
            return "Refreshed[redacted]";
        }
    }

    Refreshed refresh(SessionState state, Instant at) {
        Instant now = at.truncatedTo(ChronoUnit.SECONDS);
        Instant absolute = Objects.requireNonNull(state.login().expiresAt());
        Instant expires = now.plus(Duration.ofMinutes(30));
        if (absolute.isBefore(expires)) expires = absolute.truncatedTo(ChronoUnit.SECONDS);
        if (!at.isBefore(expires)) throw com.moduta.account.domain.AccountError.ACC_TOKEN_INVALID.failure();
        return new Refreshed(
                keys.sign(
                        state.accountId(),
                        java.util.Objects.requireNonNull(state.sessionId()),
                        state.sessionVersion(),
                        now,
                        expires),
                "rt_" + randomToken(),
                expires,
                absolute,
                state.type());
    }

    void checkBeforeReturn() {
        if (!keys.currentValid()) throw com.moduta.account.domain.AccountError.ACC_SESSION_NOT_ISSUED.failure();
    }

    private String randomToken() {
        byte[] token = new byte[32];
        random.nextBytes(token);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(token);
    }
}
