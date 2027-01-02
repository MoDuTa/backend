package com.moduta.account.application.staff;

import com.moduta.account.application.staff.DriverLockResult.Kind;
import com.moduta.account.domain.SessionState;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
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
    private final Clock clock;

    static final Duration RESPONSE_WAIT = Duration.ofSeconds(3);
    // 최초 확인과 같은 복구 여유를 두어 Redis 준비와 DB 잠금 중에 다른 작업기가 회수하지 않게 한다.
    static final Duration FIRST_RETRY_DELAY = Duration.ofSeconds(5);
    static final Duration CLAIM_DURATION = RESPONSE_WAIT.plus(FIRST_RETRY_DELAY);

    record Attempt(
            String tenant,
            String driver,
            String id,
            @Nullable String claim,
            int count) {}

    record Pending(String actor, boolean notified, Instant applyUntil, Instant firstDeadline) {}

    void execute(Attempt a) {
        if (!ready(a, false)) return;
        var result = DriverLockResult.call(client, a, clock);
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

    boolean ready(Attempt a, boolean manual) {
        return jdbc.sql("""
            UPDATE driver_stop_request r SET sent_at=coalesce(sent_at,clock_timestamp())
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING' AND (manual_at IS NOT NULL)=?
              AND check_count=? AND claim_id IS NOT DISTINCT FROM ? AND coalesce(claim_until,first_deadline)>clock_timestamp()
              AND EXISTS (SELECT FROM tenant_followup t WHERE t.tenant_id=r.tenant_id AND t.ended_at IS NULL)
            """)
                        .params(a.tenant(), a.driver(), a.id(), manual, a.count())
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
        var state = lockDriver(a);
        if (state == null) return Outcome.IGNORED;
        var pending = pending(a, false);
        if (pending.isEmpty()) return Outcome.IGNORED;
        var row = pending.get();
        var now = time.now();
        if (!now.isBefore(row.applyUntil())) {
            if (a.claim() != null) unknown(a, row.applyUntil());
            return Outcome.IGNORED;
        }
        if (result.kind() == Kind.MANUAL) {
            alerts.handoff(a, now);
            return Outcome.IGNORED;
        }
        if (!result.decided()) {
            // 최초 응답이 없으면 접수 때 예약한 첫 재확인 시각을 뒤로 미루지 않는다.
            if (a.claim() != null || now.isBefore(row.firstDeadline())) unknown(a, now);
            return Outcome.IGNORED;
        }
        if (before.recordNo() != state.recordNo()) return Outcome.RETRY;
        finish(a, result, state, row, now);
        return Outcome.CHANGED;
    }

    @Nullable
    SessionState lockDriver(Attempt a) {
        // F-ACC-23과 같은 순서로 관할, 계정, 중지 요청을 잠근다.
        if (!jdbc.sql("SELECT ended_at IS NULL FROM tenant_followup WHERE tenant_id=? FOR SHARE")
                .param(a.tenant())
                .query(Boolean.class)
                .single()) return null;
        var state = sessions.driver(a.tenant(), a.driver(), true);
        if (!"STOPPING".equals(state.status())) return null;
        return state;
    }

    Optional<Pending> pending(Attempt a, boolean manual) {
        return jdbc.sql("""
            SELECT actor_id,pending_response_at IS NOT NULL,coalesce(claim_until,next_check_at),first_deadline
            FROM driver_stop_request WHERE tenant_id=? AND driver_id=? AND stop_id=?
            AND status='PENDING' AND (manual_at IS NOT NULL)=? AND check_count=? AND claim_id IS NOT DISTINCT FROM ?
            FOR UPDATE
            """)
                .params(a.tenant(), a.driver(), a.id(), manual, a.count())
                .param(a.claim())
                .query((r, n) -> new Pending(
                        r.getString(1),
                        r.getBoolean(2),
                        r.getTimestamp(3).toInstant(),
                        r.getTimestamp(4).toInstant()))
                .optional();
    }

    void finish(Attempt a, DriverLockResult result, SessionState state, Pending row, Instant now) {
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
    }

    // 기한이 끝난 선점도 그 회차의 미확정으로 마감한다.
    void unknown(Attempt a, Instant ended) {
        if (a.count() == 10) {
            alerts.handoff(a, time.now());
            return;
        }
        Duration delay = switch (a.count()) {
            case 0 -> FIRST_RETRY_DELAY;
            case 1 -> Duration.ofMinutes(1);
            case 2 -> Duration.ofMinutes(5);
            default -> Duration.ofMinutes(15);
        };
        jdbc.sql("""
            UPDATE driver_stop_request SET next_check_at=?,claim_id=NULL,claim_until=NULL
            WHERE tenant_id=? AND driver_id=? AND stop_id=? AND status='PENDING' AND manual_at IS NULL
            """)
                .params(Timestamp.from(ended.plus(delay)), a.tenant(), a.driver(), a.id())
                .update();
    }
}
