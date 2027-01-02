package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

/** F-ACC-05 로그아웃 */
@Service
@RequiredArgsConstructor
public class LogoutSession {
    private final SessionTermination termination;
    private final SigningKeys keys;
    private final DatabaseTime time;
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
        try {
            return logout(c);
        } catch (BusinessException e) {
            if (e.getErrorCode() == ACC_SESSION_SYNC_FAILED) throw ACC_TEMPORARY_UNAVAILABLE.failure();
            throw e;
        } catch (DataAccessException | TransactionException e) {
            throw ACC_TEMPORARY_UNAVAILABLE.failure();
        }
    }

    private String logout(Logout c) {
        var hash = c.refreshToken() == null ? "" : AccountInputs.digest(c.refreshToken());
        var target =
                c.accessToken() == null ? lookup.byRefreshHash(hash, false) : keys.verify(c.accessToken(), time.now());
        if (target.isEmpty()) return "NOT_CURRENT";
        var access = target.get();
        boolean ended = termination.endCurrent(
                access,
                "LOGOUT",
                "LOGOUT",
                state -> c.refreshToken() == null
                        || lookup.byRefreshHash(hash, false)
                                .filter(access::equals)
                                .isPresent());
        return ended ? "ENDED" : "NOT_CURRENT";
    }
}
