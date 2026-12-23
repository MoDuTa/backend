package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.domain.*;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-05 로그아웃 */
@Service
@RequiredArgsConstructor
public class LogoutSession {
    private final SessionTermination termination;
    private final LoginAudit audit;
    private final Clock clock;
    private final SigningKeys keys;
    private final TransactionTemplate tx;
    private final SessionLookup lookup;

    public record Logout(
            @Nullable String accessToken, @Nullable String refreshToken) {
        @Override
        public String toString() {
            return "Logout[redacted]";
        }
    }

    public String execute(Logout c) {
        if ((c.accessToken() == null) == (c.refreshToken() == null)) throw ACC_INVALID_REQUEST.failure();
        var hash = c.refreshToken() == null ? "" : AccountInputs.digest(c.refreshToken());
        var target = c.accessToken() == null ? lookup.byRefreshHash(hash, false) : keys.verify(c.accessToken());
        if (target.isEmpty()) return "NOT_CURRENT";
        var access = target.get();
        return tx.execute(s -> {
            var locked = lookup.current(access, true);
            if (locked.isEmpty()
                    || (c.refreshToken() != null
                            && lookup.byRefreshHash(hash, false)
                                    .filter(access::equals)
                                    .isEmpty())) return "NOT_CURRENT";
            var state = locked.get();
            var now = clock.instant();
            termination.end(state, now, "LOGOUT");
            audit.changed("LOGOUT", state.accountId(), state.roleCode(), state.accountId(), state.tenantId(), now);
            return "ENDED";
        });
    }
}
