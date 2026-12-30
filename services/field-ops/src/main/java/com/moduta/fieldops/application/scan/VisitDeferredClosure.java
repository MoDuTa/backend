package com.moduta.fieldops.application.scan;

import com.moduta.fieldops.application.port.RelocationEvents;
import com.moduta.fieldops.application.port.RelocationEvents.Completed;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-FOP-07·08·10·D-FOP-35 미확정 스캔·미발견 보고 정리 뒤 보류된 방문 취소·완료·종료 마감 공통 처리. */
@Component
@RequiredArgsConstructor
class VisitDeferredClosure {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final RelocationEvents relocationEvents;

    private record FreshVisitRow(
            String visitId,
            String centerId,
            String placeType,
            @Nullable String stationId,
            String status,
            int collectedQty,
            int deployedQty,
            @Nullable OffsetDateTime startedAt) {}

    private record TenantClosureRow(
            @Nullable Long closureAppliedNo, @Nullable OffsetDateTime closureReflectedAt) {}

    private record DriverLoadRow(int normalLoad, int brokenLoad) {}

    boolean hasRemainingPending(String visitId) {
        return jdbc.sql("""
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
    }

    boolean hasDeferredStationClosed(String visitId) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where visit_id = :visitId
                       and scan_type = 'NORMAL_DEPLOY'
                       and status = 'FAILED'
                       and fail_code = 'STATION_NOT_OPERATING'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
    }

    /** 호출자는 전역 잠금 순서(driver -> visit)로 해당 기사와 방문 행을 이미 잠근 상태여야 한다. */
    boolean apply(@Nullable String visitId, String driverId, OffsetDateTime settledAt, boolean recalcAlreadyRequested) {
        if (visitId == null || hasRemainingPending(visitId)) {
            return false;
        }
        FreshVisitRow fresh = jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, collected_qty, deployed_qty, started_at
                  from visit
                 where visit_id = ?
                """)
                .param(visitId)
                .query((rs, idx) -> {
                    OffsetDateTime started = rs.getObject("started_at", OffsetDateTime.class);
                    return new FreshVisitRow(
                            rs.getString("visit_id"),
                            rs.getString("center_id"),
                            rs.getString("place_type"),
                            rs.getString("station_id"),
                            rs.getString("status"),
                            rs.getInt("collected_qty"),
                            rs.getInt("deployed_qty"),
                            started == null ? null : started.withOffsetSameInstant(KST));
                })
                .optional()
                .orElse(null);
        if (fresh == null || !("PLANNED".equals(fresh.status()) || "WORKING".equals(fresh.status()))) {
            return false;
        }

        // 1) D-FOP-29·35: 운영 종료가 이미 반영된 경우 일반 마감보다 운영 종료 마감을 최우선으로 적용한다.
        TenantClosureRow tenantClosure = findTenantClosure();
        if (tenantClosure != null
                && tenantClosure.closureAppliedNo() != null
                && tenantClosure.closureReflectedAt() != null) {
            boolean confirmedAfterClosure = "WORKING".equals(fresh.status())
                    || hasNotFoundReflectedAfterClosure(fresh.visitId(), tenantClosure.closureReflectedAt());
            if (confirmedAfterClosure) {
                boolean counted =
                        "STATION".equals(fresh.placeType()) && (fresh.collectedQty() + fresh.deployedQty() >= 1);
                int closed = jdbc.sql("""
                        update visit
                           set status = 'DONE',
                               closed_at = :settledAt,
                               close_reason = 'TENANT_ENDED',
                               is_relocation_counted = :counted
                         where visit_id = :visitId
                           and status in ('PLANNED', 'WORKING')
                        """)
                        .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("counted", counted)
                        .param("visitId", fresh.visitId())
                        .update();
                if (closed == 1) {
                    closeOpenVisitTasks(fresh.visitId(), settledAt);
                    if (counted && fresh.stationId() != null) {
                        relocationEvents.record(new Completed(
                                fresh.visitId(),
                                fresh.stationId(),
                                settledAt,
                                fresh.deployedQty(),
                                fresh.collectedQty()));
                    }
                    return true;
                }
            } else if ("PLANNED".equals(fresh.status())) {
                int canceled = jdbc.sql("""
                        update visit
                           set status = 'CANCELED',
                               closed_at = :settledAt,
                               close_reason = 'TENANT_ENDED'
                         where visit_id = :visitId
                           and status = 'PLANNED'
                        """)
                        .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("visitId", fresh.visitId())
                        .update();
                if (canceled == 1) {
                    cancelVisitTasks(fresh.visitId(), settledAt);
                    return true;
                }
            }
            return false;
        }

        // 2) F-FOP-07 E5, D-FOP-35: 미착수 PLANNED 방문에서 보류된 대여소 비운영 취소 재판정
        if ("PLANNED".equals(fresh.status()) && hasDeferredStationClosed(fresh.visitId())) {
            int canceled = jdbc.sql("""
                    update visit
                       set status = 'CANCELED',
                           closed_at = :settledAt,
                           close_reason = 'STATION_CLOSED'
                     where visit_id = :visitId
                       and status = 'PLANNED'
                    """)
                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("visitId", fresh.visitId())
                    .update();
            if (canceled == 1) {
                cancelVisitTasks(fresh.visitId(), settledAt);
                if (!recalcAlreadyRequested) {
                    requestRecalc(fresh.centerId());
                }
                return true;
            }
            return false;
        }

        // 3) API-FOP-31 · D-FOP-38: 센터 방문에 확정된 CENTER_INTAKE가 있고 고장·정상 적재가 모두 0이면 자동 완료 재판정
        if ("CENTER".equals(fresh.placeType()) && hasConfirmedCenterIntake(fresh.visitId())) {
            DriverLoadRow driverLoad =
                    jdbc.sql("""
                            select normal_load, broken_load
                              from driver
                             where driver_id = ?
                            """).param(driverId).query(DriverLoadRow.class).single();
            if (driverLoad.brokenLoad() == 0 && driverLoad.normalLoad() == 0) {
                int closed = jdbc.sql("""
                        update visit
                           set status = 'DONE',
                               started_at = coalesce(started_at, :settledAt),
                               closed_at = :settledAt,
                               is_relocation_counted = false
                         where visit_id = :visitId
                           and status in ('PLANNED', 'WORKING')
                        """)
                        .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("visitId", fresh.visitId())
                        .update();
                if (closed == 1) {
                    closeOpenVisitTasks(fresh.visitId(), settledAt);
                    if (!recalcAlreadyRequested) {
                        requestRecalc(fresh.centerId());
                    }
                    return true;
                }
                return false;
            }
        }

        // 4) F-FOP-08 A1: 미발견 보고가 반영되어 열린 작업이 모두 끝난 방문의 완료 마감 재판정
        if (hasReflectedNotFound(fresh.visitId()) && !hasOpenVisitTask(fresh.visitId())) {
            String closeReason = fresh.startedAt() == null ? "ALL_NOT_FOUND" : null;
            boolean counted = "STATION".equals(fresh.placeType()) && (fresh.collectedQty() + fresh.deployedQty() >= 1);
            int closed = jdbc.sql("""
                    update visit
                       set status = 'DONE',
                           closed_at = :settledAt,
                           close_reason = :closeReason,
                           is_relocation_counted = :counted
                     where visit_id = :visitId
                       and status in ('PLANNED', 'WORKING')
                    """)
                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("closeReason", closeReason, Types.VARCHAR)
                    .param("counted", counted)
                    .param("visitId", fresh.visitId())
                    .update();
            if (closed == 1) {
                if (counted && fresh.stationId() != null) {
                    relocationEvents.record(new Completed(
                            fresh.visitId(), fresh.stationId(), settledAt, fresh.deployedQty(), fresh.collectedQty()));
                }
                if (!recalcAlreadyRequested) {
                    requestRecalc(fresh.centerId());
                }
                return true;
            }
        }
        return false;
    }

    private @Nullable TenantClosureRow findTenantClosure() {
        return jdbc.sql("""
                select closure_applied_no, closure_reflected_at
                  from tenant_snapshot
                 where singleton_id = 1
                   for share
                """)
                .query((rs, idx) -> {
                    OffsetDateTime reflected = rs.getObject("closure_reflected_at", OffsetDateTime.class);
                    return new TenantClosureRow(
                            rs.getObject("closure_applied_no", Long.class),
                            reflected == null ? null : reflected.withOffsetSameInstant(KST));
                })
                .optional()
                .orElse(null);
    }

    private boolean hasNotFoundReflectedAfterClosure(String visitId, OffsetDateTime closureReflectedAt) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from not_found_report
                     where visit_id = :visitId
                       and status = 'REFLECTED'
                       and settled_at >= :closureReflectedAt
                )
                """)
                .param("visitId", visitId)
                .param("closureReflectedAt", closureReflectedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .query(Boolean.class)
                .single();
    }

    private boolean hasReflectedNotFound(String visitId) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from not_found_report
                     where visit_id = :visitId
                       and status = 'REFLECTED'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
    }

    private boolean hasOpenVisitTask(String visitId) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from visit_task
                     where visit_id = :visitId
                       and status = 'OPEN'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
    }

    private boolean hasConfirmedCenterIntake(String visitId) {
        return jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where visit_id = :visitId
                       and scan_type = 'CENTER_INTAKE'
                       and status = 'CONFIRMED'
                )
                """).param("visitId", visitId).query(Boolean.class).single();
    }

    private void closeOpenVisitTasks(String visitId, OffsetDateTime closedAt) {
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
    }

    private void cancelVisitTasks(String visitId, OffsetDateTime closedAt) {
        jdbc.sql("""
                with tasks as (
                    update visit_task
                       set status = 'CANCELED',
                           closed_at = :closedAt
                     where visit_id = :visitId and status = 'OPEN'
                    returning task_id
                )
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :closedAt
                  from tasks
                 where task_bike.task_id = tasks.task_id
                   and task_bike.status = 'PENDING'
                """)
                .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("visitId", visitId)
                .update();
    }

    private void requestRecalc(String centerId) {
        jdbc.sql("""
                insert into center_state(center_id, recalc_requested_seq)
                values (:centerId, 1)
                on conflict (center_id) do update
                   set recalc_requested_seq = center_state.recalc_requested_seq + 1
                """).param("centerId", centerId).update();
    }
}
