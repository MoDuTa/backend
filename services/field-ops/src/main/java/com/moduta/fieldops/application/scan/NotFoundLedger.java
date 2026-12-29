package com.moduta.fieldops.application.scan;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BIKE_ALREADY_RECOVERED;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_BIKE_SCAN_PENDING;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_IDEMPOTENCY_CONFLICT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_INVALID_INPUT;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_SESSION_NOT_ACTIVE;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_TASK_BIKE_NOT_FOUND;
import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_VISIT_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.port.NotFoundAlerts;
import com.moduta.fieldops.application.port.RelocationEvents;
import com.moduta.fieldops.application.port.RelocationEvents.Completed;
import com.moduta.fieldops.application.port.RentalScanPort.RecoveryFailureReply;
import com.moduta.fieldops.application.scan.dto.NotFoundCommand;
import com.moduta.fieldops.application.scan.dto.NotFoundResult;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-FOP-08 자전거별 현장 미발견 보고 선저장·멱등 검증·조건부 정리 원장. */
@Component
@RequiredArgsConstructor
public class NotFoundLedger {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final Pattern BIKE_NO_PATTERN = Pattern.compile("^[0-9]{3}-[0-9]{6}$");
    private static final long ALERT_VALID_HOURS = 24L;

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;
    private final BusinessNumbers numbers;
    private final NotFoundAlerts notFoundAlerts;
    private final RelocationEvents relocationEvents;

    public record PendingNotFound(
            String notFoundId,
            String driverId,
            String visitId,
            String taskId,
            String bikeNo,
            OffsetDateTime reportedAt) {}

    public record Prepared(
            @Nullable NotFoundResult settled, @Nullable PendingNotFound pending) {
        public static Prepared alreadySettled(NotFoundResult result) {
            return new Prepared(result, null);
        }

        public static Prepared needsCall(PendingNotFound pending) {
            return new Prepared(null, pending);
        }
    }

    private record DriverSessionRow(@Nullable String activeSessionId) {}

    private record VisitRow(
            String visitId,
            String centerId,
            String placeType,
            @Nullable String stationId,
            String status,
            int collectedQty,
            int deployedQty,
            @Nullable OffsetDateTime startedAt) {}

    private record TargetBikeRow(String taskId, @Nullable String reportId, String bikeStatus, String taskStatus) {}

    private record NotFoundRow(
            String notFoundId,
            String requestKey,
            String driverId,
            String visitId,
            String taskId,
            String bikeNo,
            @Nullable String reportId,
            String memo,
            OffsetDateTime reportedAt,
            String status,
            @Nullable String failCode) {}

    public void validateInput(NotFoundCommand cmd) {
        if (cmd.requestKey().isBlank()
                || cmd.requestKey().length() > 80
                || cmd.visitId().isBlank()
                || cmd.visitId().length() > 40
                || !BIKE_NO_PATTERN.matcher(cmd.bikeNo()).matches()) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
        String trimmedMemo = cmd.memo().trim();
        if (trimmedMemo.length() < 5 || trimmedMemo.length() > 300) {
            throw new BusinessException(FOP_INVALID_INPUT);
        }
    }

    /** Tx1: Idempotency-Key 검증, 회수 대상·미확정 스캔 검증, PROCESSING 미발견 보고 선저장. */
    public Prepared prepare(NotFoundCommand cmd) {
        String normalizedMemo = cmd.memo().trim();
        // 전역 잠금 순서: driver -> visit
        var driver = lockDriver(cmd.driverId());
        if (driver == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        NotFoundRow existing = findByRequestKey(cmd.driverId(), cmd.requestKey());
        if (existing != null) {
            if (!existing.visitId().equals(cmd.visitId())
                    || !existing.bikeNo().equals(cmd.bikeNo())
                    || !existing.memo().equals(normalizedMemo)) {
                throw new BusinessException(FOP_IDEMPOTENCY_CONFLICT);
            }
            if (!"PROCESSING".equals(existing.status())) {
                return Prepared.alreadySettled(toResult(existing, isVisitClosed(existing.visitId())));
            }
            return Prepared.needsCall(toPending(existing));
        }

        if (driver.activeSessionId() == null) {
            throw new BusinessException(FOP_SESSION_NOT_ACTIVE);
        }

        VisitRow visit = lockVisit(cmd.visitId(), cmd.driverId());
        if (visit == null) {
            throw new BusinessException(FOP_VISIT_NOT_FOUND);
        }

        // 최초 Idempotency-Key를 잃어도 같은 기사·방문·자전거에 PROCESSING 보고가 남아 있으면 기존 미발견 번호로 재확인한다.
        NotFoundRow ownProcessing = findOwnProcessing(cmd.driverId(), cmd.visitId(), cmd.bikeNo());
        if (ownProcessing != null) {
            return Prepared.needsCall(toPending(ownProcessing));
        }

        TargetBikeRow target = jdbc.sql("""
                select tb.task_id, tb.report_id, tb.status as bike_status, vt.status as task_status
                  from visit_task vt
                  join task_bike tb on tb.task_id = vt.task_id
                 where vt.visit_id = :visitId
                   and vt.work_type = 'BROKEN_RECOVER'
                   and tb.bike_no = :bikeNo
                 order by case
                              when tb.status = 'PENDING' then 0
                              when tb.status = 'RECOVERED' then 1
                              else 2
                          end,
                          vt.task_id asc
                 limit 1
                """)
                .param("visitId", cmd.visitId())
                .param("bikeNo", cmd.bikeNo())
                .query(TargetBikeRow.class)
                .optional()
                .orElse(null);
        if (target == null) {
            throw new BusinessException(FOP_TASK_BIKE_NOT_FOUND);
        }
        if ("RECOVERED".equals(target.bikeStatus())) {
            throw new BusinessException(FOP_BIKE_ALREADY_RECOVERED);
        }
        if (!"PENDING".equals(target.bikeStatus())
                || !"OPEN".equals(target.taskStatus())
                || !("PLANNED".equals(visit.status()) || "WORKING".equals(visit.status()))) {
            throw new BusinessException(FOP_TASK_BIKE_NOT_FOUND);
        }

        boolean bikePending =
                jdbc.sql("""
                select exists (
                    select 1
                      from scan
                     where bike_no = :bikeNo and status = 'PROCESSING'
                ) or exists (
                    select 1
                      from not_found_report
                     where bike_no = :bikeNo and status = 'PROCESSING'
                )
                """).param("bikeNo", cmd.bikeNo()).query(Boolean.class).single();
        if (bikePending) {
            throw new BusinessException(FOP_BIKE_SCAN_PENDING);
        }

        String notFoundId = numbers.next();
        OffsetDateTime reportedAt = dbTime.now().atOffset(KST);
        try {
            jdbc.sql("""
                    insert into not_found_report(
                        not_found_id, request_key, driver_id, visit_id, task_id,
                        bike_no, report_id, memo, reported_at, status
                    ) values (
                        :notFoundId, :requestKey, :driverId, :visitId, :taskId,
                        :bikeNo, :reportId, :memo, :reportedAt, 'PROCESSING'
                    )
                    """)
                    .param("notFoundId", notFoundId)
                    .param("requestKey", cmd.requestKey())
                    .param("driverId", cmd.driverId())
                    .param("visitId", cmd.visitId())
                    .param("taskId", target.taskId())
                    .param("bikeNo", cmd.bikeNo())
                    .param("reportId", target.reportId(), Types.VARCHAR)
                    .param("memo", normalizedMemo)
                    .param("reportedAt", reportedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        } catch (DataIntegrityViolationException ex) {
            String message = rootMessage(ex);
            if (message.contains("uq_nf_request")) {
                throw new BusinessException(FOP_IDEMPOTENCY_CONFLICT);
            }
            if (message.contains("uq_nf_bike_open")) {
                throw new BusinessException(FOP_BIKE_SCAN_PENDING);
            }
            throw ex;
        }

        return Prepared.needsCall(new PendingNotFound(
                notFoundId, cmd.driverId(), cmd.visitId(), target.taskId(), cmd.bikeNo(), reportedAt));
    }

    /** Tx2: API-RNT-36 회수 실패 신고 응답을 조건부 갱신으로 1회만 반영한다. */
    public NotFoundResult settle(String notFoundId, RecoveryFailureReply reply) {
        NotFoundRow initial = requireById(notFoundId);
        // 전역 잠금 순서: driver -> visit
        lockDriver(initial.driverId());
        VisitRow visit = lockVisit(initial.visitId(), initial.driverId());
        NotFoundRow row = requireById(notFoundId);

        if (!"PROCESSING".equals(row.status())) {
            return toResult(row, isVisitClosed(row.visitId()));
        }

        OffsetDateTime settledAt = dbTime.now().atOffset(KST);
        boolean reflected = "APPLIED".equals(reply.result());
        String newStatus = reflected ? "REFLECTED" : "FAILED";
        String failCode = reflected ? null : (reply.rejectCode() != null ? reply.rejectCode() : "REJECTED");

        int updated = jdbc.sql("""
                update not_found_report
                   set status = :status,
                       settled_at = :settledAt,
                       fail_code = :failCode
                 where not_found_id = :notFoundId
                   and status = 'PROCESSING'
                """)
                .param("status", newStatus)
                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("failCode", failCode, Types.VARCHAR)
                .param("notFoundId", notFoundId)
                .update();

        if (updated == 1) {
            if (reflected) {
                int bikeUpdated = jdbc.sql("""
                        update task_bike
                           set status = 'NOT_FOUND',
                               closed_at = :settledAt
                         where task_id = :taskId
                           and bike_no = :bikeNo
                           and status = 'PENDING'
                        """)
                        .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("taskId", row.taskId())
                        .param("bikeNo", row.bikeNo())
                        .update();
                if (bikeUpdated != 1) {
                    throw new IllegalStateException(
                            "미발견 반영 대상 자전거가 PENDING 상태가 아닙니다: taskId=" + row.taskId() + ", bikeNo=" + row.bikeNo());
                }

                notFoundAlerts.record(new NotFoundAlerts.NotFound(
                        row.notFoundId(),
                        row.visitId(),
                        row.driverId(),
                        row.bikeNo(),
                        row.reportId(),
                        settledAt,
                        settledAt.plusHours(ALERT_VALID_HOURS)));

                jdbc.sql("""
                        update visit_task
                           set status = case when visit_id is not null then 'DONE' else 'CANCELED' end,
                               closed_at = :settledAt
                         where task_id = :taskId
                           and status = 'OPEN'
                           and not exists (
                               select 1
                                 from task_bike tb
                                where tb.task_id = visit_task.task_id
                                  and tb.status = 'PENDING'
                           )
                        """)
                        .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("taskId", row.taskId())
                        .update();

                if (visit != null && ("PLANNED".equals(visit.status()) || "WORKING".equals(visit.status()))) {
                    boolean hasRemainingWork = jdbc.sql("""
                            select exists (
                                select 1 from visit_task where visit_id = :visitId and status = 'OPEN'
                            ) or exists (
                                select 1 from scan where visit_id = :visitId and status = 'PROCESSING'
                            ) or exists (
                                select 1 from not_found_report where visit_id = :visitId and status = 'PROCESSING'
                            )
                            """)
                            .param("visitId", visit.visitId())
                            .query(Boolean.class)
                            .single();
                    if (!hasRemainingWork) {
                        String closeReason = visit.startedAt() == null ? "ALL_NOT_FOUND" : null;
                        boolean counted = "STATION".equals(visit.placeType())
                                && (visit.collectedQty() + visit.deployedQty() >= 1);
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
                                .param("visitId", visit.visitId())
                                .update();
                        if (closed == 1 && counted && visit.stationId() != null) {
                            relocationEvents.record(new Completed(
                                    visit.visitId(),
                                    visit.stationId(),
                                    settledAt,
                                    visit.deployedQty(),
                                    visit.collectedQty()));
                        }
                    }
                    requestRecalc(visit.centerId());
                }
            }

            // 처리 중 미발견 보고 때문에 보류됐던 STATION_CLOSED 취소와 운영 종료 마감을 이어서 처리한다.
            applyDeferredVisitClosure(visit, settledAt);
        }

        NotFoundRow latest = requireById(notFoundId);
        return toResult(latest, isVisitClosed(latest.visitId()));
    }

    /** 무응답 시 현재 DB 상태를 읽어 응답한다. */
    public NotFoundResult readUnsettled(String notFoundId) {
        NotFoundRow row = requireById(notFoundId);
        return toResult(row, isVisitClosed(row.visitId()));
    }

    private @Nullable DriverSessionRow lockDriver(String driverId) {
        return jdbc.sql("""
                select active_session_id
                  from driver
                 where driver_id = ?
                   for update
                """)
                .param(driverId)
                .query(DriverSessionRow.class)
                .optional()
                .orElse(null);
    }

    private @Nullable VisitRow lockVisit(String visitId, String driverId) {
        return jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, collected_qty, deployed_qty, started_at
                  from visit
                 where visit_id = :visitId and driver_id = :driverId
                   for update
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .query((rs, idx) -> {
                    OffsetDateTime started = rs.getObject("started_at", OffsetDateTime.class);
                    return new VisitRow(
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
    }

    private void applyDeferredVisitClosure(@Nullable VisitRow lockedVisit, OffsetDateTime settledAt) {
        if (lockedVisit == null) {
            return;
        }
        boolean hasRemainingPending = jdbc.sql("""
                select exists (
                    select 1 from scan where visit_id = :visitId and status = 'PROCESSING'
                ) or exists (
                    select 1 from not_found_report where visit_id = :visitId and status = 'PROCESSING'
                )
                """)
                .param("visitId", lockedVisit.visitId())
                .query(Boolean.class)
                .single();
        if (hasRemainingPending) {
            return;
        }

        VisitRow fresh = jdbc.sql("""
                select visit_id, center_id, place_type, station_id, status, collected_qty, deployed_qty, started_at
                  from visit
                 where visit_id = ?
                """)
                .param(lockedVisit.visitId())
                .query((rs, idx) -> {
                    OffsetDateTime started = rs.getObject("started_at", OffsetDateTime.class);
                    return new VisitRow(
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
            return;
        }

        if ("PLANNED".equals(fresh.status())) {
            boolean hasDeferredStationClosed = jdbc.sql("""
                    select exists (
                        select 1
                          from scan
                         where visit_id = :visitId
                           and scan_type = 'NORMAL_DEPLOY'
                           and status = 'FAILED'
                           and fail_code = 'STATION_NOT_OPERATING'
                    )
                    """)
                    .param("visitId", fresh.visitId())
                    .query(Boolean.class)
                    .single();
            if (hasDeferredStationClosed) {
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
                    requestRecalc(fresh.centerId());
                }
                return;
            }
        }

        Long closureAppliedNo = jdbc.sql("""
                select closure_applied_no
                  from tenant_snapshot
                 where singleton_id = 1
                   for share
                """)
                .query((rs, idx) -> rs.getObject("closure_applied_no", Long.class))
                .optional()
                .orElse(null);
        if (closureAppliedNo == null) {
            return;
        }
        if ("WORKING".equals(fresh.status())) {
            boolean counted = "STATION".equals(fresh.placeType()) && (fresh.collectedQty() + fresh.deployedQty() >= 1);
            int closed = jdbc.sql("""
                    update visit
                       set status = 'DONE',
                           closed_at = :settledAt,
                           close_reason = 'TENANT_ENDED',
                           is_relocation_counted = :counted
                     where visit_id = :visitId
                       and status = 'WORKING'
                    """)
                    .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("counted", counted)
                    .param("visitId", fresh.visitId())
                    .update();
            if (closed == 1) {
                closeOpenVisitTasks(fresh.visitId(), settledAt);
                if (counted && fresh.stationId() != null) {
                    relocationEvents.record(new Completed(
                            fresh.visitId(), fresh.stationId(), settledAt, fresh.deployedQty(), fresh.collectedQty()));
                }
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
            }
        }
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

    private @Nullable NotFoundRow findOwnProcessing(String driverId, String visitId, String bikeNo) {
        return jdbc.sql("""
                select not_found_id, request_key, driver_id, visit_id, task_id,
                       bike_no, report_id, memo, reported_at, status, fail_code
                  from not_found_report
                 where driver_id = :driverId
                   and visit_id = :visitId
                   and bike_no = :bikeNo
                   and status = 'PROCESSING'
                 limit 1
                """)
                .param("driverId", driverId)
                .param("visitId", visitId)
                .param("bikeNo", bikeNo)
                .query(this::mapRow)
                .optional()
                .orElse(null);
    }

    private @Nullable NotFoundRow findByRequestKey(String driverId, String requestKey) {
        return jdbc.sql("""
                select not_found_id, request_key, driver_id, visit_id, task_id,
                       bike_no, report_id, memo, reported_at, status, fail_code
                  from not_found_report
                 where driver_id = :driverId and request_key = :requestKey
                """)
                .param("driverId", driverId)
                .param("requestKey", requestKey)
                .query(this::mapRow)
                .optional()
                .orElse(null);
    }

    private NotFoundRow requireById(String notFoundId) {
        return jdbc.sql("""
                select not_found_id, request_key, driver_id, visit_id, task_id,
                       bike_no, report_id, memo, reported_at, status, fail_code
                  from not_found_report
                 where not_found_id = ?
                """)
                .param(notFoundId)
                .query(this::mapRow)
                .optional()
                .orElseThrow(() -> new IllegalStateException("미발견 보고를 찾을 수 없습니다: " + notFoundId));
    }

    private NotFoundRow mapRow(java.sql.ResultSet rs, int idx) throws java.sql.SQLException {
        return new NotFoundRow(
                rs.getString("not_found_id"),
                rs.getString("request_key"),
                rs.getString("driver_id"),
                rs.getString("visit_id"),
                rs.getString("task_id"),
                rs.getString("bike_no"),
                rs.getString("report_id"),
                rs.getString("memo"),
                rs.getObject("reported_at", OffsetDateTime.class).withOffsetSameInstant(KST),
                rs.getString("status"),
                rs.getString("fail_code"));
    }

    private boolean isVisitClosed(String visitId) {
        String status = jdbc.sql("select status from visit where visit_id = ?")
                .param(visitId)
                .query(String.class)
                .optional()
                .orElse(null);
        return "DONE".equals(status) || "CANCELED".equals(status) || "SKIPPED".equals(status);
    }

    private static PendingNotFound toPending(NotFoundRow row) {
        return new PendingNotFound(
                row.notFoundId(), row.driverId(), row.visitId(), row.taskId(), row.bikeNo(), row.reportedAt());
    }

    private static NotFoundResult toResult(NotFoundRow row, boolean isVisitClosed) {
        return new NotFoundResult(
                row.notFoundId(), row.bikeNo(), row.status(), row.failCode(), row.reportedAt(), isVisitClosed);
    }

    private static String rootMessage(Throwable ex) {
        Throwable cursor = ex;
        while (cursor.getCause() != null) {
            cursor = cursor.getCause();
        }
        String msg = cursor.getMessage();
        return msg == null ? "" : msg;
    }
}
