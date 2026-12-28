package com.moduta.fieldops.application.route;

import static com.moduta.fieldops.domain.FieldOpsErrorCode.FOP_DRIVER_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.route.dto.RouteResult.*;
import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-06 추천 동선과 지도 조회(API-FOP-22). */
@Service
@RequiredArgsConstructor
public class GetDriverRoute {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);

    private final JdbcClient jdbc;
    private final DatabaseTime dbTime;

    private record DriverRow(
            @Nullable String centerId, @Nullable String activeSessionId, int normalLoad, int brokenLoad) {}

    private record CenterStateRow(
            @Nullable String currentAiPlanId,
            long lastPolicySeq,
            long planVersion,
            @Nullable OffsetDateTime planConfirmedAt) {}

    private record VisitRow(
            String visitId,
            int visitSeq,
            String placeType,
            @Nullable String stationId,
            String centerId,
            @Nullable BigDecimal targetLatitude,
            @Nullable BigDecimal targetLongitude,
            @Nullable OffsetDateTime locationCheckedAt,
            String status,
            String origin,
            @Nullable OffsetDateTime etaAt) {}

    private record StationStatusRow(String stationId, int availableCount, OffsetDateTime stockAsOf) {}

    private record BrokenCountRow(String stationId, int count) {}

    private record BasisRow(String stationId, int minQty, int targetQty, int maxQty) {}

    private record TargetRow(String stationId, @Nullable Integer targetStock) {}

    private record TaskRow(
            String visitId,
            String taskId,
            String workType,
            int assignedQty,
            int doneQty,
            @Nullable String appliedRule) {}

    private record BikeRow(
            String taskId, String bikeNo, @Nullable String reportSummary, String status) {}

    @Transactional(readOnly = true)
    public Route execute(String driverId) {
        var driver = jdbc.sql("""
                select center_id, active_session_id, normal_load, broken_load
                  from driver
                 where driver_id = ?
                """)
                .param(driverId)
                .query(DriverRow.class)
                .optional()
                .orElseThrow(() -> new BusinessException(FOP_DRIVER_NOT_FOUND));

        Instant now = dbTime.now();
        OffsetDateTime nowKst = now.atOffset(KST);

        CenterStateRow state = driver.centerId() == null ? null : findCenterState(driver.centerId());
        long planVersion = state == null ? 0L : state.planVersion();
        OffsetDateTime planConfirmedAt = state == null ? null : state.planConfirmedAt();
        String validAiPlanId = (driver.centerId() != null && state != null && state.currentAiPlanId() != null)
                ? findValidAiPlanId(driver.centerId(), state.currentAiPlanId(), nowKst)
                : null;
        boolean isForecastMissing = validAiPlanId == null;

        if (driver.activeSessionId() == null) {
            return new Route(
                    planVersion,
                    planConfirmedAt,
                    null,
                    isForecastMissing,
                    driver.normalLoad(),
                    driver.brokenLoad(),
                    List.of());
        }

        OffsetDateTime departureAt = jdbc.sql("""
                select last_plan_departure_at
                  from driver_session
                 where session_id = ?
                   and last_plan_departure_at is not null
                """)
                .param(driver.activeSessionId())
                .query((rs, idx) -> toKstRequired(rs.getObject("last_plan_departure_at", OffsetDateTime.class)))
                .optional()
                .orElse(null);

        List<VisitRow> visitRows = jdbc.sql("""
                select visit_id,
                       visit_seq,
                       place_type,
                       station_id,
                       center_id,
                       target_latitude,
                       target_longitude,
                       location_checked_at,
                       status,
                       origin,
                       eta_at
                  from visit
                 where driver_id = :driverId
                   and session_id = :sessionId
                   and status in ('PLANNED', 'WORKING')
                 order by visit_seq asc, visit_id asc
                """)
                .param("driverId", driverId)
                .param("sessionId", driver.activeSessionId())
                .query((rs, idx) -> new VisitRow(
                        rs.getString("visit_id"),
                        rs.getInt("visit_seq"),
                        rs.getString("place_type"),
                        rs.getString("station_id"),
                        rs.getString("center_id"),
                        rs.getBigDecimal("target_latitude"),
                        rs.getBigDecimal("target_longitude"),
                        toKst(rs.getObject("location_checked_at", OffsetDateTime.class)),
                        rs.getString("status"),
                        rs.getString("origin"),
                        toKst(rs.getObject("eta_at", OffsetDateTime.class))))
                .list();

        if (visitRows.isEmpty()) {
            return new Route(
                    planVersion,
                    planConfirmedAt,
                    departureAt,
                    isForecastMissing,
                    driver.normalLoad(),
                    driver.brokenLoad(),
                    List.of());
        }

        List<String> stationIds = visitRows.stream()
                .filter(v -> "STATION".equals(v.placeType()))
                .map(VisitRow::stationId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        Map<String, StationStatusRow> statusByStation = loadStationStatuses(stationIds);
        Map<String, Integer> brokenByStation = loadBrokenCounts(stationIds);
        Map<String, BasisRow> basisByStation = (driver.centerId() != null && validAiPlanId != null)
                ? loadStockBases(driver.centerId(), validAiPlanId, stationIds)
                : Map.of();
        Map<String, Integer> targetByStation = (driver.centerId() != null && state != null && validAiPlanId != null)
                ? loadValidTruckTargets(driver.centerId(), validAiPlanId, state.lastPolicySeq(), stationIds, nowKst)
                : Map.of();

        List<String> visitIds = visitRows.stream().map(VisitRow::visitId).toList();
        Map<String, List<Task>> tasksByVisit = loadTasksByVisit(visitIds);

        List<Visit> visits = visitRows.stream()
                .map(v -> toVisit(v, statusByStation, brokenByStation, basisByStation, targetByStation, tasksByVisit))
                .toList();

        return new Route(
                planVersion,
                planConfirmedAt,
                departureAt,
                isForecastMissing,
                driver.normalLoad(),
                driver.brokenLoad(),
                visits);
    }

    private @Nullable CenterStateRow findCenterState(String centerId) {
        return jdbc.sql("""
                select current_ai_plan_id, last_policy_seq, plan_version, plan_confirmed_at
                  from center_state
                 where center_id = ?
                """)
                .param(centerId)
                .query((rs, idx) -> new CenterStateRow(
                        rs.getString("current_ai_plan_id"),
                        rs.getLong("last_policy_seq"),
                        rs.getLong("plan_version"),
                        toKst(rs.getObject("plan_confirmed_at", OffsetDateTime.class))))
                .optional()
                .orElse(null);
    }

    private @Nullable String findValidAiPlanId(String centerId, String aiPlanId, OffsetDateTime now) {
        boolean valid = jdbc.sql("""
                select exists (
                    select 1
                      from ai_plan
                     where center_id = :centerId
                       and ai_plan_id = :aiPlanId
                       and window_start <= :now
                       and :now < window_end
                )
                """)
                .param("centerId", centerId)
                .param("aiPlanId", aiPlanId)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .query(Boolean.class)
                .single();
        return valid ? aiPlanId : null;
    }

    private Map<String, StationStatusRow> loadStationStatuses(List<String> stationIds) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        Map<String, StationStatusRow> result = new HashMap<>();
        jdbc.sql("""
                select station_id, available_count, stock_as_of
                  from station_status
                 where station_id in (:stationIds)
                """)
                .param("stationIds", stationIds)
                .query((rs, idx) -> new StationStatusRow(
                        rs.getString("station_id"),
                        rs.getInt("available_count"),
                        toKstRequired(rs.getObject("stock_as_of", OffsetDateTime.class))))
                .list()
                .forEach(row -> result.put(row.stationId(), row));
        return Map.copyOf(result);
    }

    private Map<String, Integer> loadBrokenCounts(List<String> stationIds) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> result = new HashMap<>();
        jdbc.sql("""
                select station_id, count(*) as cnt
                  from recovery_target
                 where station_id in (:stationIds)
                 group by station_id
                """)
                .param("stationIds", stationIds)
                .query((rs, idx) -> new BrokenCountRow(rs.getString("station_id"), rs.getInt("cnt")))
                .list()
                .forEach(row -> result.put(row.stationId(), row.count()));
        return Map.copyOf(result);
    }

    private Map<String, BasisRow> loadStockBases(String centerId, String aiPlanId, List<String> stationIds) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        Map<String, BasisRow> result = new HashMap<>();
        jdbc.sql("""
                select station_id, min_qty, target_qty, max_qty
                  from station_stock_basis
                 where center_id = :centerId
                   and ai_plan_id = :aiPlanId
                   and station_id in (:stationIds)
                """)
                .param("centerId", centerId)
                .param("aiPlanId", aiPlanId)
                .param("stationIds", stationIds)
                .query(BasisRow.class)
                .list()
                .forEach(row -> result.put(row.stationId(), row));
        return Map.copyOf(result);
    }

    private Map<String, Integer> loadValidTruckTargets(
            String centerId, String aiPlanId, long lastPolicySeq, List<String> stationIds, OffsetDateTime now) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> result = new HashMap<>();
        jdbc.sql("""
                select station_id, target_stock
                  from truck_target
                 where center_id = :centerId
                   and ai_plan_id = :aiPlanId
                   and policy_seq >= :lastPolicySeq
                   and station_id in (:stationIds)
                   and valid_from <= :now
                   and :now < valid_until
                   and target_stock is not null
                """)
                .param("centerId", centerId)
                .param("aiPlanId", aiPlanId)
                .param("lastPolicySeq", lastPolicySeq)
                .param("stationIds", stationIds)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .query((rs, idx) ->
                        new TargetRow(rs.getString("station_id"), rs.getObject("target_stock", Integer.class)))
                .list()
                .forEach(row -> {
                    if (row.targetStock() != null) {
                        result.put(row.stationId(), row.targetStock());
                    }
                });
        return Map.copyOf(result);
    }

    private Map<String, List<Task>> loadTasksByVisit(List<String> visitIds) {
        List<TaskRow> taskRows =
                jdbc.sql("""
                select visit_id, task_id, work_type, assigned_qty, done_qty, applied_rule
                  from visit_task
                 where visit_id in (:visitIds)
                   and status = 'OPEN'
                 order by priority asc, task_id asc
                """).param("visitIds", visitIds).query(TaskRow.class).list();
        if (taskRows.isEmpty()) {
            return Map.of();
        }

        List<String> taskIds = taskRows.stream().map(TaskRow::taskId).toList();
        Map<String, List<TaskBike>> bikesByTask = new HashMap<>();
        jdbc.sql("""
                select task_id, bike_no, report_summary, status
                  from task_bike
                 where task_id in (:taskIds)
                 order by bike_no asc
                """)
                .param("taskIds", taskIds)
                .query(BikeRow.class)
                .list()
                .forEach(b -> bikesByTask
                        .computeIfAbsent(b.taskId(), k -> new ArrayList<>())
                        .add(new TaskBike(b.bikeNo(), b.reportSummary(), b.status())));

        Map<String, List<Task>> tasksByVisit = new HashMap<>();
        for (var t : taskRows) {
            tasksByVisit
                    .computeIfAbsent(t.visitId(), k -> new ArrayList<>())
                    .add(new Task(
                            t.taskId(),
                            t.workType(),
                            t.assignedQty(),
                            t.doneQty(),
                            t.appliedRule(),
                            bikesByTask.getOrDefault(t.taskId(), List.of())));
        }
        return Map.copyOf(tasksByVisit);
    }

    private Visit toVisit(
            VisitRow v,
            Map<String, StationStatusRow> statusByStation,
            Map<String, Integer> brokenByStation,
            Map<String, BasisRow> basisByStation,
            Map<String, Integer> targetByStation,
            Map<String, List<Task>> tasksByVisit) {
        Stock stock = null;
        if ("STATION".equals(v.placeType()) && v.stationId() != null) {
            StationStatusRow st = statusByStation.get(v.stationId());
            BasisRow basis = basisByStation.get(v.stationId());
            stock = new Stock(
                    st == null ? null : st.availableCount(),
                    brokenByStation.getOrDefault(v.stationId(), 0),
                    st == null ? null : st.stockAsOf(),
                    basis == null ? null : basis.minQty(),
                    basis == null ? null : basis.targetQty(),
                    basis == null ? null : basis.maxQty(),
                    targetByStation.get(v.stationId()));
        }
        return new Visit(
                v.visitId(),
                v.visitSeq(),
                v.placeType(),
                v.stationId(),
                "CENTER".equals(v.placeType()) ? v.centerId() : null,
                v.targetLatitude(),
                v.targetLongitude(),
                v.locationCheckedAt(),
                v.status(),
                v.origin(),
                v.etaAt(),
                stock,
                tasksByVisit.getOrDefault(v.visitId(), List.of()));
    }

    private static @Nullable OffsetDateTime toKst(@Nullable OffsetDateTime value) {
        return value == null ? null : value.withOffsetSameInstant(KST);
    }

    private static OffsetDateTime toKstRequired(OffsetDateTime value) {
        return value.withOffsetSameInstant(KST);
    }
}
