package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.CleanupLog.Reason.*;
import static com.moduta.tenant.application.tenant.CleanupLog.Task.*;
import static com.moduta.tenant.application.tenant.CleanupQueries.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.port.CleanupPort;
import com.moduta.tenant.application.port.CleanupPort.End;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. 등록 취소는 F-TNT-19에서 이미 정리를 마쳤다. */
@Service
@RequiredArgsConstructor
public class CheckCleanup {
    private final Optional<CleanupPort> provider;
    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final TenantTransitions transitions;
    private final StatusReservations reservations;
    private final DatabaseTime clock;
    private final ApplicationEventPublisher changes;

    private record Attempt(End end, boolean prepared, String rowVersion) {}

    public void execute() {
        if (provider.isEmpty()) return;
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("정리 조회는 트랜잭션 밖에서 시작해야 합니다");
        var candidates = jdbc.sql("""
            SELECT tenant_id FROM tenant WHERE operation_status='ENDED' AND termination_type='NORMAL'
              AND cleanup_completed_at IS NULL ORDER BY tenant_id
            """).query(String.class).list();
        for (String id : candidates) {
            var log = new CleanupLog(id);
            try {
                var attempt = transaction.execute(s -> begin(id));
                if (attempt.isEmpty()) continue;
                var current = attempt.get();
                log.identify(current.end());
                if (!current.prepared() || ready(provider.get(), current.end(), log))
                    transaction.executeWithoutResult(s -> complete(current));
            } catch (RuntimeException unavailable) {
                log.report(CLEANUP, INTERNAL_ERROR);
            }
        }
    }

    private Optional<Attempt> begin(String id) {
        var area = transitions.area(id, true);
        if (!"ENDED".equals(area.status())) return Optional.empty();
        var state = reservations.state(area);
        // 새 시도가 시작되면 이전 조회의 늦은 성공도 폐기한다. 업무 버전과 상태 번호는 바꾸지 않는다.
        return jdbc.sql("""
            UPDATE tenant SET updated_at=clock_timestamp()
            WHERE tenant_id=? AND termination_type='NORMAL' AND cleanup_completed_at IS NULL
            RETURNING xmin::text
            """)
                .param(id)
                .query(String.class)
                .optional()
                .map(token -> new Attempt(new End(id, area.applied()), state.prepared(), token));
    }

    private boolean ready(CleanupPort port, End end, CleanupLog log) {
        var rental = start(() -> port.remainingRentals(end));
        var field = start(() -> port.fieldOperations(end));
        var report = start(() -> port.reports(end));
        // 병렬로 시작한 세 조회 중 한 곳이 보류돼도 다른 곳의 사유를 빠뜨리지 않는다.
        var rentalsReady = log.attempt(RENTAL, () -> {
            var r = await(rental);
            reflected(end, r, true);
            OffsetDateTime.parse(text(r, "countedAt"));
            return empty(number(r, "remainingCount"));
        });
        var fieldReady = log.attempt(FIELD_OPS, () -> {
            var f = await(field);
            reflected(end, f, false);
            OffsetDateTime.parse(text(f, "checkedAt"));
            boolean ready = yes(f, "isCleanupReady");
            long total = number(f, "remainingTotal");
            long details = number(f, "activeSessionCount")
                    + number(f, "openVisitCount")
                    + number(f, "pendingScanCount")
                    + number(f, "pendingHandoverBikeCount");
            require(total == details && ready == (total == 0));
            return empty(total);
        });
        var reportsReady = log.attempt(REPORT, () -> {
            var p = await(report);
            reflected(end, p, true);
            return empty(number(p, "openReportCount") + number(p, "pendingIntakeCount"));
        });
        return Boolean.TRUE.equals(rentalsReady)
                && Boolean.TRUE.equals(fieldReady)
                && Boolean.TRUE.equals(reportsReady);
    }

    private boolean empty(long remaining) {
        if (remaining > 0) throw new Rejected(REMAINING);
        return true;
    }

    private void reflected(End end, JsonNode data, boolean nullableAppliedNo) {
        require(end.tenantId().equals(text(data, "tenantId")));
        boolean reflected = yes(data, "isEndReflected");
        // 대여·신고는 사본이 없으면 적용 번호가 null일 수 있다.
        if (nullableAppliedNo && !reflected && data.path("appliedNo").isNull()) throw new Rejected(END_NOT_REFLECTED);
        if (number(data, "appliedNo") < end.endAppliedNo()) throw new Rejected(APPLIED_NO_BEHIND);
        if (!reflected) throw new Rejected(END_NOT_REFLECTED);
    }

    private void complete(Attempt attempt) {
        var end = attempt.end();
        var area = transitions.area(end.tenantId(), true);
        if (!"ENDED".equals(area.status()) || area.applied() != end.endAppliedNo()) return;
        var state = reservations.state(area);
        if (state.prepared() != attempt.prepared()) return;
        boolean hide = state.activated();
        long latest = hide ? area.latest() + 1 : area.latest();
        if (jdbc.sql("""
            UPDATE tenant SET cleanup_completed_at=?,latest_status_change_no=?,version=version+1
            WHERE tenant_id=? AND operation_status='ENDED' AND termination_type='NORMAL'
              AND applied_status_change_no=? AND cleanup_completed_at IS NULL AND xmin::text=?
            """)
                        .params(Timestamp.from(clock.now()), latest, area.id(), area.applied(), attempt.rowVersion())
                        .update()
                != 1) return;
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no)
            VALUES (?,'CLEANUP','SYSTEM',?)
            """).param(area.id()).param(hide ? latest : null).update();
        if (hide) changes.publishEvent(new RefreshTenantStatus.Changed(area.id()));
    }
}
