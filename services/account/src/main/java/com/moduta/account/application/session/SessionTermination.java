package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.domain.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Instant;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-ACC-05 로그아웃과 F-ACC-01 번호 분리. 실제로 끝낸 세션만 통지한다. */
@Component
@RequiredArgsConstructor
public class SessionTermination {
    private final SessionStore store;
    private final SessionReplica replica;
    private final Outbox outbox;

    record End(String accountId, String roleCode, String sessionId, Instant endedAt, String reason) {}

    public void ended(SessionState state, Instant now, String reason) {
        var id = state.sessionId();
        var expires = state.login().expiresAt();
        if (id == null
                || expires == null
                || !now.isBefore(expires)
                || !Set.of("CITIZEN", "DRIVER").contains(state.roleCode())) return;
        var event = OutboxEvent.of(
                        new EventType<>("EV-ACC-02", 1, End.class),
                        "session-ended",
                        state.accountId(),
                        new End(state.accountId(), state.roleCode(), id, now, reason))
                .withOccurredAt(now);
        if (state.tenantId() != null) event = event.withTenant(new TenantId(state.tenantId()));
        outbox.add(event);
    }

    public void end(SessionState state, Instant now, String reason) {
        if (state.sessionId() == null) return;
        try {
            if (!replica.prepare(state.accountId(), state.recordNo() + 1)) throw ACC_SESSION_SYNC_FAILED.failure();
        } catch (org.springframework.dao.DataAccessException e) {
            throw ACC_SESSION_SYNC_FAILED.failure();
        }
        if (!store.revoke(state, now.plusSeconds(1), now)) throw ACC_SESSION_SYNC_FAILED.failure();
        ended(state, now, reason);
    }
}
