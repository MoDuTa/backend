package com.moduta.account.application.staff;

import com.moduta.account.application.staff.DriverLockResult.Kind;
import com.moduta.account.domain.SessionState;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-ACC-17·25 배송기사 계정 중지와 결과 재확인. S5 최초 확인과 자동 확인은 같은 요청 번호를 쓴다. */
@Component
@RequiredArgsConstructor
class DriverStopCheck {
    private final DriverStopSessions sessions;
    private final StaffEvents events;
    private final DriverStopAlerts alerts;
    private final com.moduta.account.infra.client.DriverLockClient client;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime time;

    record Attempt(
            String tenant,
            String driver,
            String id,
            @Nullable String claim,
            int count) {}

    private record Pending(String actor, boolean notified, Instant deadline) {}

    void execute(Attempt a) {
        if (!ready(a)) return;
        var result = DriverLockResult.call(client, a);
        for (int retry = 0; retry < 3; retry++) {
            var before = sessions.driver(a.tenant(), a.driver(), false);
            if (!"STOPPING".equals(before.status())) return;
            if (result.decided() && !sessions.prepare(before)) continue;
            var changed = tx.execute(transaction -> apply(a, result, before));
            if (changed == Outcome.RETRY) continue;
            if (changed == Outcome.CHANGED) sessions.publish(before, time.now());
            return;
        }
        // 순번 충돌이 이어지면 최초 기한 또는 선점 기한으로 복구한다.
    }

    private boolean ready(Attempt a) {
        return jdbc.sql("""
            UPDATE driver_stop_request r SET sent_at=coalesce(sent_at,clock_timestamp())
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING' AND manual_at IS NULL
              AND check_count=? AND claim_id IS NOT DISTINCT FROM ? AND coalesce(claim_until,first_deadline)>clock_timestamp()
              AND EXISTS (SELECT FROM tenant_followup t WHERE t.tenant_id=r.tenant_id AND t.ended_at IS NULL)
            """)
                        .params(a.tenant(), a.driver(), a.id(), a.count())
                        .param(a.claim())
                        .update()
                == 1;
    }

    private enum Outcome {
        CHANGED,
        IGNORED,
        RETRY
    }

    private Outcome apply(Attempt a, DriverLockResult result, SessionState before) {
        // F-ACC-23과 같은 순서로 관할, 계정, 중지 요청을 잠근다.
        if (!jdbc.sql("SELECT ended_at IS NULL FROM tenant_followup WHERE tenant_id=? FOR SHARE")
                .param(a.tenant())
                .query(Boolean.class)
                .single()) return Outcome.IGNORED;
        var state = sessions.driver(a.tenant(), a.driver(), true);
        if (!"STOPPING".equals(state.status())) return Outcome.IGNORED;
        var pending = jdbc.sql("""
            SELECT actor_id,pending_response_at IS NOT NULL,coalesce(claim_until,first_deadline)
            FROM driver_stop_request WHERE tenant_id=? AND driver_id=? AND stop_id=?
            AND status='PENDING' AND manual_at IS NULL AND check_count=? AND claim_id IS NOT DISTINCT FROM ?
            FOR UPDATE
            """)
                .params(a.tenant(), a.driver(), a.id(), a.count())
                .param(a.claim())
                .query((r, n) -> new Pending(
                        r.getString(1), r.getBoolean(2), r.getTimestamp(3).toInstant()))
                .optional();
        if (pending.isEmpty()) return Outcome.IGNORED;
        var row = pending.get();
        var now = time.now();
        if (!now.isBefore(row.deadline())) {
            if (a.claim() != null) unknown(a, row.deadline());
            return Outcome.IGNORED;
        }
        if (result.kind() == Kind.MANUAL) {
            alerts.handoff(a, now);
            return Outcome.IGNORED;
        }
        if (!result.decided()) {
            unknown(a, now);
            return Outcome.IGNORED;
        }
        if (before.recordNo() != state.recordNo()) return Outcome.RETRY;
        boolean stop = result.kind() == Kind.LOCKED;
        sessions.change(state, stop ? "STOPPED" : "ACTIVE", now);
        jdbc.sql("""
            UPDATE driver_stop_request SET status=?,confirmed_reason=?,result_reason=?,load_count=?,
              next_check_at=NULL,claim_id=NULL,claim_until=NULL
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING'
            """)
                .param(stop ? "CONFIRMED" : "RESTORED")
                .param(stop ? "ADMIN" : null)
                .param(result.reason())
                .param(result.loadCount())
                .params(a.tenant(), a.driver(), a.id())
                .update();
        if (stop) events.driverStopped(row.actor(), a.driver(), a.tenant(), now);
        else events.driver(a.driver(), a.tenant(), now);
        if (!stop && row.notified())
            alerts.rejected(a, row.actor(), Objects.requireNonNull(result.reason()), result.loadCount(), now);
        return Outcome.CHANGED;
    }

    // 기한이 끝난 선점도 그 회차의 미확정으로 마감한다.
    void unknown(Attempt a, Instant ended) {
        if (a.count() == 10) {
            alerts.handoff(a, time.now());
            return;
        }
        int seconds = switch (a.count()) {
            case 0 -> 5;
            case 1 -> 60;
            case 2 -> 300;
            default -> 900;
        };
        jdbc.sql("""
            UPDATE driver_stop_request SET next_check_at=?,claim_id=NULL,claim_until=NULL
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING' AND manual_at IS NULL
            """)
                .params(Timestamp.from(ended.plusSeconds(seconds)), a.tenant(), a.driver(), a.id())
                .update();
    }
}
