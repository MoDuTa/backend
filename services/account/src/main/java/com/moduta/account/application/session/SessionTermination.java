package com.moduta.account.application.session;

import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.port.*;
import com.moduta.account.domain.*;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Clock;
import java.time.Instant;
import java.util.Set;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-05 로그아웃과 F-ACC-01 번호 분리. 실제로 끝낸 세션만 통지한다. */
@Component
@RequiredArgsConstructor
public class SessionTermination {
    private final SessionStore store;
    private final SessionReplica replica;
    private final Outbox outbox;
    private final SessionLookup lookup;
    private final TransactionTemplate tx;
    private final LoginAudit audit;
    private final Clock clock;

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

    // B.1 원본 확인 표시를 먼저 남기고, 계정 잠금 안에서 대상과 기록 순번을 다시 확인한다.
    boolean endCurrent(SigningKeys.Access access, String reason, String action, Predicate<SessionState> stillApplies) {
        for (int attempt = 0; attempt < 3; attempt++) {
            var before = lookup.current(access, false);
            if (before.isEmpty() || !stillApplies.test(before.get())) return false;
            if (!prepare(before.get())) continue;
            var outcome = tx.execute(s -> {
                var locked = lookup.current(access, true);
                if (locked.isEmpty() || !stillApplies.test(locked.get())) return Outcome.NOT_CURRENT;
                var state = locked.get();
                if (state.recordNo() != before.get().recordNo()) return Outcome.RETRY;
                var now = clock.instant();
                endPrepared(state, now, reason);
                audit.changed(action, state.accountId(), state.roleCode(), state.accountId(), state.tenantId(), now);
                return Outcome.ENDED;
            });
            if (outcome != Outcome.RETRY) return outcome == Outcome.ENDED;
        }
        throw ACC_SESSION_SYNC_FAILED.failure();
    }

    private enum Outcome {
        NOT_CURRENT,
        RETRY,
        ENDED
    }

    public boolean prepare(SessionState state) {
        try {
            return replica.prepare(state.accountId(), state.recordNo() + 1);
        } catch (org.springframework.dao.DataAccessException e) {
            throw ACC_SESSION_SYNC_FAILED.failure();
        }
    }

    public void endPrepared(SessionState state, Instant now, String reason) {
        if (!store.revoke(state, now.plusSeconds(1), now)) throw ACC_SESSION_SYNC_FAILED.failure();
        ended(state, now, reason);
    }
}
