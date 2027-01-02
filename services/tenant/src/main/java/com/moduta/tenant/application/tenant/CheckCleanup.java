package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.application.tenant.CleanupQueries.*;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.port.CleanupPort;
import com.moduta.tenant.application.port.CleanupPort.End;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. 등록 취소는 F-TNT-19에서 이미 정리를 마쳤다. */
@Service
@RequiredArgsConstructor
@Slf4j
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
            try {
                var attempt = transaction.execute(s -> begin(id));
                if (attempt.isEmpty()) continue;
                var current = attempt.get();
                if (!current.prepared() || ready(provider.get(), current.end()))
                    transaction.executeWithoutResult(s -> complete(current));
            } catch (RuntimeException unavailable) {
                log.warn("F-TNT-12 지자체 {} 정리 보류, 다음 회차에 재확인", id);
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

    private boolean ready(CleanupPort port, End end) {
        var rental = start(() -> port.remainingRentals(end));
        var field = start(() -> port.fieldOperations(end));
        var report = start(() -> port.reports(end));
        var r = rental.join();
        var f = field.join();
        var p = report.join();
        if (!reflected(end, r) || !reflected(end, f) || !reflected(end, p)) return false;
        OffsetDateTime.parse(text(r, "countedAt"));
        OffsetDateTime.parse(text(f, "checkedAt"));
        return number(r, "remainingCount") == 0
                && yes(f, "isCleanupReady")
                && number(f, "remainingTotal") == 0
                && number(f, "activeSessionCount") == 0
                && number(f, "openVisitCount") == 0
                && number(f, "pendingScanCount") == 0
                && number(f, "pendingHandoverBikeCount") == 0
                && number(p, "openReportCount") == 0
                && number(p, "pendingIntakeCount") == 0;
    }

    private boolean reflected(End end, JsonNode data) {
        return end.tenantId().equals(text(data, "tenantId"))
                && number(data, "appliedNo") >= end.endAppliedNo()
                && yes(data, "isEndReflected");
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
