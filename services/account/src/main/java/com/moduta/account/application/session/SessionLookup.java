package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.domain.*;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** F-ACC-04 토큰 재발급, F-ACC-05 로그아웃 세션 대조 */
@Service
@RequiredArgsConstructor
class SessionLookup {
    private final JdbcClient jdbc;
    private final SessionStore store;
    private final DatabaseTime time;

    Optional<SigningKeys.Access> byRefreshHash(String hash, boolean includeUsed) {
        String sql =
                "SELECT account_id,session_id,session_version FROM login_session WHERE refresh_hash=? AND absolute_expires_at>clock_timestamp()";
        if (includeUsed)
            sql +=
                    " UNION ALL SELECT account_id,session_id,session_version FROM reused_current_refresh WHERE token_hash=?";
        var query = jdbc.sql(sql).param(hash);
        if (includeUsed) query = query.param(hash);
        return query.query((r, n) -> new SigningKeys.Access(r.getString(1), r.getString(2), r.getLong(3), null))
                .optional();
    }

    Optional<SessionState> current(SigningKeys.Access access, boolean lock) {
        return checked(access, lock).map(Checked::state);
    }

    record Checked(SessionState state, Instant at) {}

    Optional<Checked> checked(SigningKeys.Access access, boolean lock) {
        if (lock)
            jdbc.sql("SELECT account_id FROM account WHERE account_id=? FOR UPDATE")
                    .param(access.accountId())
                    .query(String.class)
                    .optional();
        return store.find(access.accountId(), false)
                .map(state -> new Checked(state, time.now()))
                .filter(v -> access.accessExpiresAt() == null || v.at().isBefore(access.accessExpiresAt()))
                .filter(v -> "VALID"
                        .equals(v.state()
                                .check(access.sessionId(), access.version(), v.at())
                                .result()));
    }
}
