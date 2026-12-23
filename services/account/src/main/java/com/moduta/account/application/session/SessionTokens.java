package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.domain.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-04 토큰 재발급. 교체된 토큰은 발급됐던 세션에 한해서만 재사용으로 본다. */
@Service
@RequiredArgsConstructor
public class SessionTokens {
    private final JdbcClient jdbc;
    private final SessionTermination termination;
    private final LoginAudit audit;
    private final Clock clock;
    private final LoginTokens tokens;
    private final TransactionTemplate tx;

    private final SessionLookup lookup;

    public Object execute(String refresh) {
        if (refresh == null || refresh.isBlank() || refresh.length() > 512) throw ACC_TOKEN_INVALID.failure();
        String hash = AccountInputs.digest(refresh);
        var access = lookup.byRefreshHash(hash, true).orElseThrow(ACC_TOKEN_INVALID::failure);
        var result = tx.execute(s -> {
            var state = lookup.current(access, true).orElseThrow(ACC_TOKEN_INVALID::failure);
            if (state.status().equals("STOPPING") && state.changeRequired()) throw ACC_LOGOUT_ONLY.failure();
            var now = clock.instant();
            if (lookup.byRefreshHash(hash, false).filter(access::equals).isEmpty()) {
                if (lookup.byRefreshHash(hash, true).filter(access::equals).isEmpty())
                    throw ACC_TOKEN_INVALID.failure();
                termination.end(state, now, "TOKEN_REUSED");
                audit.changed(
                        "TOKEN_REUSE_DETECTED",
                        state.accountId(),
                        state.roleCode(),
                        state.accountId(),
                        state.tenantId(),
                        now);
                return Optional.<LoginTokens.Refreshed>empty();
            }
            var issued = tokens.refresh(state);
            jdbc.sql(
                            "INSERT INTO used_refresh(token_hash,account_id,session_id,session_version,used_at,expires_at) SELECT refresh_hash,account_id,session_id,session_version,?,absolute_expires_at FROM login_session WHERE account_id=? AND refresh_hash=?")
                    .params(Timestamp.from(now), state.accountId(), hash)
                    .update();
            if (jdbc.sql(
                                    "UPDATE login_session SET refresh_hash=? WHERE account_id=? AND refresh_hash=? AND absolute_expires_at>clock_timestamp()")
                            .params(AccountInputs.digest(issued.refreshToken()), state.accountId(), hash)
                            .update()
                    != 1) throw ACC_TOKEN_INVALID.failure();
            return Optional.of(issued);
        });
        var refreshed = result.orElseThrow(ACC_TOKEN_REUSED::failure);
        var latest = lookup.current(access, false).orElseThrow(ACC_SESSION_NOT_ISSUED::failure);
        if (!latest.type().equals(refreshed.sessionType())
                || lookup.byRefreshHash(AccountInputs.digest(refreshed.refreshToken()), false)
                        .filter(access::equals)
                        .isEmpty()) throw ACC_SESSION_NOT_ISSUED.failure();
        return refreshed;
    }
}
