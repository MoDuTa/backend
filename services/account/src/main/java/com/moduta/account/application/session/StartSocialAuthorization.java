package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.SocialProvider;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.web.user.CurrentUser;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-02 시민 소셜 로그인, F-ACC-27 시민 소셜 계정 연결 */
@Service
@RequiredArgsConstructor
public class StartSocialAuthorization {
    private final SocialProvider client;
    private final SocialTickets tickets;
    private final SocialAccounts accounts;
    private final BusinessNumbers numbers;

    public enum Purpose {
        LOGIN,
        LINK,
        WITHDRAWAL
    }

    public record Result(String authorizationId, String authorizeUrl, Instant expiresAt) {
        @Override
        public String toString() {
            return "Authorization[redacted]";
        }
    }

    @Transactional
    public Result execute(Purpose purpose, String provider, @Nullable CurrentUser user) {
        SocialAccounts.provider(provider);
        SocialTickets.Link binding = null;
        if (purpose != Purpose.LOGIN) {
            accounts.lock(Objects.requireNonNull(user), purpose == Purpose.LINK);
            var link = accounts.link(user.userId(), provider);
            if (purpose == Purpose.LINK && link.isPresent()) throw ACC_SOCIAL_LINK_EXISTS.failure();
            if (purpose == Purpose.WITHDRAWAL) binding = link.orElseThrow(ACC_SOCIAL_IDENTITY_MISMATCH::failure);
        }
        String state = numbers.next();
        String url = client.authorizeUrl(provider, state);
        tickets.cleanExpired();
        return new Result(state, url, tickets.create(state, purpose.name(), provider, user, binding));
    }
}
