package com.moduta.fieldops.application.route;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SCAN_PENDING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_WORKING;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.port.RelocationEvents;
import com.moduta.fieldops.application.port.RelocationEvents.Completed;
import com.moduta.fieldops.application.route.dto.RouteResult;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-07 대여소 작업 완료와 센터 방문 완료 및 EV-FOP-01 발행(API-FOP-29). */
@Service
@RequiredArgsConstructor
public class CompleteVisit {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;
    private final RelocationEvents relocationEvents;

    private record DriverLoad(int normalLoad, int brokenLoad) {}

    private record VisitRow(
            String visitId,
            String centerId,
            String placeType,
            @Nullable String stationId,
            String status,
            @Nullable OffsetDateTime closedAt,
            int collectedQty,
            int deployedQty,
            boolean isRelocationCounted) {}

    @Transactional
    public RouteResult.Completed execute(String driverId, String visitId) {
        if (visitId.isBlank() || visitId.length() > 40) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }

        // 전역 잠금 순서: driver -> visit
        var driver = jdbc.sql("""
                select normal_load, broken_load
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query(DriverLoad.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_VISIT_NOT_FOUND));

        var visit = jdbc.sql("""
                select visit_id,
                       center_id,
                       place_type,
                       station_id,
                       status,
                       closed_at,
                       collected_qty,
                       deployed_qty,
                       is_relocation_counted
                  from visit
                 where visit_id = :visitId and driver_id = :driverId
                   for update
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .query((rs, idx) -> {
                    OffsetDateTime closed = rs.getObject("closed_at", OffsetDateTime.class);
                    return new VisitRow(
                            rs.getString("visit_id"),
                            rs.getString("center_id"),
                            rs.getString("place_type"),
                            rs.getString("station_id"),
                            rs.getString("status"),
                            closed == null ? null : closed.withOffsetSameInstant(KST),
                            rs.getInt("collected_qty"),
                            rs.getInt("deployed_qty"),
                            rs.getBoolean("is_relocation_counted"));
                })
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_VISIT_NOT_FOUND));

        if ("DONE".equals(visit.status())) {
            OffsetDateTime closedAt = visit.closedAt();
            if (closedAt == null) {
                throw new IllegalStateException("완료 방문에 종료 시각이 없습니다: " + visitId);
            }
            return new RouteResult.Completed(
                    visit.visitId(),
                    "DONE",
                    closedAt,
                    visit.collectedQty(),
                    visit.deployedQty(),
                    visit.isRelocationCounted(),
                    driver.normalLoad(),
                    driver.brokenLoad());
        }

        if (!"WORKING".equals(visit.status()) || "OUTSIDE".equals(visit.placeType())) {
            throw new BusinessException(FOP_VISIT_NOT_WORKING);
        }

        boolean hasPendingScan =
                jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where visit_id = :visitId and status = 'PROCESSING'
                ) or exists (
                    select 1
                      from not_found_report
                     where visit_id = :visitId and status = 'PROCESSING'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
        if (hasPendingScan) {
            throw new BusinessException(FOP_SCAN_PENDING);
        }

        OffsetDateTime closedAt = dbTime.now().atOffset(KST);
        boolean isRelocationCounted =
                "STATION".equals(visit.placeType()) && (visit.collectedQty() + visit.deployedQty() >= 1);

        int updated = jdbc.sql("""
                update visit
                   set status = 'DONE',
                       closed_at = :closedAt,
                       is_relocation_counted = :counted
                 where visit_id = :visitId
                   and driver_id = :driverId
                   and status = 'WORKING'
                """)
                .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("counted", isRelocationCounted)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .update();

        if (updated == 1) {
            jdbc.sql("""
                    with closed_tasks as (
                        update visit_task
                           set status = 'DONE',
                               closed_at = :closedAt
                         where visit_id = :visitId and status = 'OPEN'
                        returning task_id
                    )
                    update task_bike
                       set status = 'RELEASED',
                           closed_at = :closedAt
                      from closed_tasks
                     where task_bike.task_id = closed_tasks.task_id
                       and task_bike.status = 'PENDING'
                    """)
                    .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("visitId", visitId)
                    .update();

            if (isRelocationCounted && visit.stationId() != null) {
                relocationEvents.record(new Completed(
                        visit.visitId(), visit.stationId(), closedAt, visit.deployedQty(), visit.collectedQty()));
            }

            jdbc.sql("""
                    insert into center_state(center_id, recalc_requested_seq)
                    values (:centerId, 1)
                    on conflict (center_id) do update
                       set recalc_requested_seq = center_state.recalc_requested_seq + 1
                    """).param("centerId", visit.centerId()).update();
        }

        return new RouteResult.Completed(
                visit.visitId(),
                "DONE",
                closedAt,
                visit.collectedQty(),
                visit.deployedQty(),
                isRelocationCounted,
                driver.normalLoad(),
                driver.brokenLoad());
    }
}
