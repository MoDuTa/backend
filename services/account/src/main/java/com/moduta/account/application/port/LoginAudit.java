package com.moduta.account.application.port;

import com.moduta.account.domain.SessionState;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** F-ACC-03 로그인 감사 기록 */
public interface LoginAudit {
    void changed(
            String action, String actorId, String actorRole, String target, @Nullable String tenantId, Instant time);

    void systemChanged(String action, String target, Instant occurredAt);

    void record(SessionState state, Instant occurredAt);
}
