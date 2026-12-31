package com.moduta.policy.application.operating;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-16 지자체 변경 반영과 정기 대조. 예정과 적용은 서로 다른 번호로 비교한다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantStatus {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final TerminateReservations reservations;
    private final CreateInitialPolicy initial;

    public record Change(
            String id,
            long latest,
            long applied,
            @Nullable TenantStatus status,
            @Nullable Instant scheduledEnd,
            @Nullable Instant endedAt) {}

    public enum Mode {
        RECONCILE,
        DAILY,
        KEEP_END
    }

    @Transactional
    public void execute(Change change, Mode mode) {
        String id = change.id();
        // 관리자 저장 및 최초 생성과 같은 순서로 잠근다.
        jdbc.sql("SELECT pg_advisory_xact_lock(24017,?)")
                .param(Integer.parseInt(id))
                .query()
                .singleRow();
        jdbc.sql("INSERT INTO tenant_snapshot(tenant_id) VALUES (?) ON CONFLICT DO NOTHING")
                .param(id)
                .update();
        reflect(change, mode);
        // 상태 번호가 그대로여도 최초 생성이 누락될 수 있다. 같은 잠금 안에서 조회 결과를 재사용한다.
        if (mode == Mode.DAILY) initial.recover(change);
    }

    private void reflect(Change change, Mode mode) {
        String id = change.id();
        record State(
                long latest,
                long applied,
                boolean pending,
                @Nullable OffsetDateTime end,
                boolean done) {}
        var state = jdbc.sql("""
                SELECT latest_no, applied_no, is_end_pending, ended_at, reconciled_at IS NOT NULL
                FROM tenant_snapshot WHERE tenant_id=? FOR UPDATE
                """)
                .param(id)
                .query((r, n) -> new State(
                        r.getLong(1),
                        r.getLong(2),
                        r.getBoolean(3),
                        r.getObject(4, OffsetDateTime.class),
                        r.getBoolean(5)))
                .single();
        if (state.done()) return;
        var end = state.end();
        if (end == null) {
            boolean newer = change.latest() > state.latest();
            boolean ending = change.status() == TenantStatus.ENDED;
            boolean apply = change.status() != null
                    && (change.applied() > state.applied()
                            || (ending && state.pending() && change.applied() == state.applied()));
            // 종료 확정에 번호가 빠졌을 때는 번호를 추측하지 않고 원본을 기다린다.
            boolean unknown = ending && change.applied() == 0;
            if (!newer && !apply && !unknown) return;
            if (apply && ending && change.endedAt() != null && change.applied() > 0) {
                end = change.endedAt().atOffset(OperatingChange.KST);
            }
            boolean pending = end == null && (state.pending() || unknown || (apply && ending));
            jdbc.sql("""
                    UPDATE tenant_snapshot SET
                      latest_no=CASE WHEN :newer THEN :latest ELSE latest_no END,
                      scheduled_end_at=CASE WHEN :newer THEN :schedule ELSE scheduled_end_at END,
                      applied_no=CASE WHEN :apply THEN :applied ELSE applied_no END,
                      is_import_open=CASE WHEN :pending THEN false WHEN :apply THEN :ready ELSE is_import_open END,
                      is_end_pending=:pending, ended_at=:end
                    WHERE tenant_id=:tenant
                    """)
                    .param("newer", newer)
                    .param("latest", change.latest())
                    .param(
                            "schedule",
                            change.scheduledEnd() == null
                                    ? null
                                    : change.scheduledEnd().atOffset(OperatingChange.KST))
                    .param("apply", apply && change.applied() > 0)
                    .param("applied", change.applied())
                    .param("ready", change.status() == TenantStatus.READY)
                    .param("pending", pending)
                    .param("end", end)
                    .param("tenant", id)
                    .update();
        }
        if (end != null && mode != Mode.KEEP_END) {
            var now = time.now().atOffset(OperatingChange.KST);
            reservations.cancel(id, end, now);
            jdbc.sql("UPDATE tenant_snapshot SET reconciled_at=? WHERE tenant_id=?")
                    .params(now, id)
                    .update();
        }
    }
}
