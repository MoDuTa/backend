package com.moduta.fieldops.application.plan;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.plan.RoutePlanGuard.DroppedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedDriverRoute;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedVisit;
import com.moduta.fieldops.application.port.AssignmentChangeAlerts;
import com.moduta.fieldops.application.port.AssignmentChangeAlerts.ChangeAlert;
import com.moduta.fieldops.application.port.RouteSolver.PlaceType;
import com.moduta.fieldops.application.port.RouteSolver.TaskWorkType;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-FOP-09 흐름 5 센터별 노선 확정 저장과 배정 변경 알림(EV-FOP-03) 기록. */
@Service
@RequiredArgsConstructor
public class CommitCenterRoutePlan {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long ALERT_VALID_MINUTES = 30L;
    private static final int MAX_TRUCK_CAPACITY = 15;
    private static final Set<String> ALLOWED_ERD_REASONS = Set.of("NO_DRIVER", "CAPACITY", "TIME_LIMIT", "COOLDOWN");

    private final JdbcClient jdbc;
    private final BusinessNumbers numbers;
    private final DatabaseTime dbTime;
    private final AssignmentChangeAlerts alerts;

    public enum CommitStatus {
        COMMITTED,
        VERSION_CONFLICT,
        TENANT_NOT_OPERATING
    }

    public record StationWorkKey(String stationId, TaskWorkType workType) {}

    public record BikeReportInfo(
            @Nullable String reportId, @Nullable String reportSummary) {}

    public record CommitCommand(
            String centerId,
            long expectedPlanVersion,
            @Nullable Long handledRecalcSeq,
            Map<String, String> sessionIdByDriver,
            Map<StationWorkKey, Integer> expectedPendingByStationWorkType,
            Map<String, String> appliedRuleByStation,
            Map<String, BikeReportInfo> reportByBikeNo,
            List<ValidatedDriverRoute> routes,
            List<DroppedTask> droppedTasks) {
        public CommitCommand {
            sessionIdByDriver = Map.copyOf(sessionIdByDriver);
            expectedPendingByStationWorkType = Map.copyOf(expectedPendingByStationWorkType);
            appliedRuleByStation = Map.copyOf(appliedRuleByStation);
            reportByBikeNo = Map.copyOf(reportByBikeNo);
            routes = List.copyOf(routes);
            droppedTasks = List.copyOf(droppedTasks);
        }

        public CommitCommand(
                String centerId,
                long expectedPlanVersion,
                Map<String, String> sessionIdByDriver,
                Map<StationWorkKey, Integer> expectedPendingByStationWorkType,
                Map<String, String> appliedRuleByStation,
                Map<String, BikeReportInfo> reportByBikeNo,
                List<ValidatedDriverRoute> routes,
                List<DroppedTask> droppedTasks) {
            this(
                    centerId,
                    expectedPlanVersion,
                    null,
                    sessionIdByDriver,
                    expectedPendingByStationWorkType,
                    appliedRuleByStation,
                    reportByBikeNo,
                    routes,
                    droppedTasks);
        }
    }

    public record CommitResult(
            CommitStatus status,
            long planVersion,
            @Nullable OffsetDateTime confirmedAt,
            int assignedVisitCount,
            int unassignedQty,
            int alertCount,
            Set<String> preservedStations) {
        public CommitResult {
            preservedStations = Set.copyOf(preservedStations);
        }
    }

    private record ActiveDriverRow(
            String driverId, @Nullable String activeSessionId, int normalLoad, int brokenLoad) {}

    private record OpenVisitRow(
            String visitId,
            String driverId,
            String sessionId,
            String placeType,
            @Nullable String stationId,
            int visitSeq,
            String status,
            String origin) {}

    private record OpenTaskRow(
            String taskId,
            @Nullable String stationId,
            String workType,
            @Nullable String visitId,
            int assignedQty,
            int doneQty,
            int priority,
            @Nullable String appliedRule,
            String origin,
            long assignSeq,
            @Nullable String unassignedReason) {}

    private record UnassignedAggregate(int quantity, int priority, String erdReason) {}

    private sealed interface OrderedSlot permits FixedVisitSlot, PlannedVisitSlot {}

    private record FixedVisitSlot(OpenVisitRow existingVisit) implements OrderedSlot {}

    private record PlannedVisitSlot(
            ValidatedVisit visit, @Nullable OpenVisitRow reusedVisit) implements OrderedSlot {}

    private record TransferCandidate(
            OpenTaskRow task,
            String fromDriverId,
            boolean isDestinationChange,
            @Nullable String newFirstStationId) {}

    private record DriverPlanContext(
            String driverId,
            String sessionId,
            @Nullable OffsetDateTime appliedScheduledDepartureAt,
            int maxWorkingSeq,
            List<OrderedSlot> orderedSlots,
            List<OpenVisitRow> obsoleteVisits,
            @Nullable String oldFirstPlannedVisitId,
            @Nullable String newFirstStationId) {}

    @Transactional
    public CommitResult execute(CommitCommand command) {
        String centerId = command.centerId();

        // 0. 지자체 운영 상태 확인(F-FOP-09 흐름 5: 운영 중이 아니면 자동 노선 반영 중단)
        String tenantStatus = jdbc.sql("select current_status from tenant_snapshot where singleton_id = 1")
                .query(String.class)
                .optional()
                .orElse(null);
        if (tenantStatus != null && !"ACTIVE".equals(tenantStatus)) {
            long currentVersion = jdbc.sql("select plan_version from center_state where center_id = :centerId")
                    .param("centerId", centerId)
                    .query(Long.class)
                    .optional()
                    .orElse(0L);
            return new CommitResult(CommitStatus.TENANT_NOT_OPERATING, currentVersion, null, 0, 0, 0, Set.of());
        }

        // 1. 전역 잠금 순서 준수(데드락 방지): driver -> visit -> visit_task -> center_state
        Map<String, String> activeSessionByDriver = new HashMap<>();
        Map<String, ActiveDriverRow> driverRowById = new HashMap<>();
        if (!command.sessionIdByDriver().isEmpty()) {
            List<String> sortedDriverIds =
                    command.sessionIdByDriver().keySet().stream().sorted().toList();
            List<ActiveDriverRow> driverRows = jdbc.sql("""
                    select driver_id, active_session_id, normal_load, broken_load
                      from driver
                     where driver_id in (:ids)
                     order by driver_id
                       for share
                    """)
                    .param("ids", sortedDriverIds)
                    .query(ActiveDriverRow.class)
                    .list();
            for (ActiveDriverRow dr : driverRows) {
                driverRowById.put(dr.driverId(), dr);
                if (dr.activeSessionId() != null) {
                    activeSessionByDriver.put(dr.driverId(), dr.activeSessionId());
                }
            }
        }

        List<OpenVisitRow> openVisits = jdbc.sql("""
                select visit_id, driver_id, session_id, place_type, station_id, visit_seq, status, origin
                  from visit
                 where center_id = :centerId
                   and status in ('PLANNED', 'WORKING')
                 order by visit_id
                   for update
                """)
                .param("centerId", centerId)
                .query(OpenVisitRow.class)
                .list();

        Set<String> lockedPlannedVisitIds = new HashSet<>(
                jdbc.sql("""
                select v.visit_id
                  from visit v
                 where v.center_id = :centerId
                   and v.status = 'PLANNED'
                   and (
                       exists (select 1 from scan s where s.visit_id = v.visit_id and s.status = 'PROCESSING')
                       or exists (select 1 from not_found_report nf where nf.visit_id = v.visit_id and nf.status = 'PROCESSING')
                   )
                """).param("centerId", centerId).query(String.class).list());

        List<OpenTaskRow> openTasks = jdbc.sql("""
                select task_id, station_id, work_type, visit_id, assigned_qty, done_qty,
                       priority, applied_rule, origin, assign_seq, unassigned_reason
                  from visit_task
                 where center_id = :centerId
                   and status = 'OPEN'
                 order by task_id
                   for update
                """)
                .param("centerId", centerId)
                .query(OpenTaskRow.class)
                .list();

        jdbc.sql("""
                insert into center_state(center_id)
                values (:centerId)
                on conflict (center_id) do nothing
                """).param("centerId", centerId).update();

        long currentPlanVersion =
                jdbc.sql("""
                select plan_version
                  from center_state
                 where center_id = :centerId
                   for update
                """).param("centerId", centerId).query(Long.class).single();

        if (currentPlanVersion != command.expectedPlanVersion()) {
            return new CommitResult(CommitStatus.VERSION_CONFLICT, currentPlanVersion, null, 0, 0, 0, Set.of());
        }

        // 2. 저장 직전 미완료 배정량 P 대칭 재확인 — 계산 중 확정된 스캔으로 P가 달라진 대여소는 이번 회차 보존
        Map<StationWorkKey, Integer> actualPending = new HashMap<>();
        for (OpenTaskRow t : openTasks) {
            if (t.visitId() != null && t.stationId() != null) {
                TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                int rem = Math.max(0, t.assignedQty() - t.doneQty());
                actualPending.merge(new StationWorkKey(t.stationId(), wt), rem, Integer::sum);
            }
        }
        Set<StationWorkKey> allPendingKeys =
                new HashSet<>(command.expectedPendingByStationWorkType().keySet());
        allPendingKeys.addAll(actualPending.keySet());
        Set<String> preservedStations = new HashSet<>();
        for (StationWorkKey key : allPendingKeys) {
            int expected = command.expectedPendingByStationWorkType().getOrDefault(key, 0);
            int actual = actualPending.getOrDefault(key, 0);
            if (actual != expected) {
                preservedStations.add(key.stationId());
            }
        }

        // 인덱스 구성
        Map<String, List<OpenVisitRow>> visitsByDriver = new HashMap<>();
        for (OpenVisitRow v : openVisits) {
            visitsByDriver.computeIfAbsent(v.driverId(), k -> new ArrayList<>()).add(v);
        }
        Map<String, List<OpenTaskRow>> tasksByVisit = new HashMap<>();
        Set<String> manualTaskVisitIds = new HashSet<>();
        Map<StationWorkKey, Deque<OpenTaskRow>> unassignedAutoByKey = new HashMap<>();
        for (OpenTaskRow t : openTasks) {
            if (t.visitId() != null) {
                tasksByVisit
                        .computeIfAbsent(t.visitId(), k -> new ArrayList<>())
                        .add(t);
                if ("MANUAL".equals(t.origin())) {
                    manualTaskVisitIds.add(t.visitId());
                }
            } else if ("AUTO".equals(t.origin()) && t.stationId() != null) {
                unassignedAutoByKey
                        .computeIfAbsent(
                                new StationWorkKey(t.stationId(), TaskWorkType.valueOf(t.workType())),
                                k -> new ArrayDeque<>())
                        .addLast(t);
            }
        }

        OffsetDateTime now = dbTime.now().atOffset(KST);
        OffsetDateTime validUntil = now.plusMinutes(ALERT_VALID_MINUTES);
        long newPlanVersion = currentPlanVersion + 1L;
        int assignedVisitCount = 0;
        int alertCount = 0;

        // 3. 기사별 반영 계획 준비: 종료 세션·잔량 변동 신규 정차·보존 방문 포함 적재 한도 초과 기사 제외 시
        //    - routeConflictStations: 기존·신규 대여소를 모두 고정점 전파해 타 기사 중복/소실 차단
        //    - preservedStations: 실제 P 변동 대여소와 건너뛴 기사의 기존 담당 대여소만 유지해, 기존 배정이 없던 신규 대여소의 미배정(droppedTasks)은 정상 저장
        Set<String> routeConflictStations = new HashSet<>(preservedStations);
        Set<String> skippedDrivers = new HashSet<>();
        List<DriverPlanContext> contexts = List.of();
        boolean propagated = true;
        while (propagated) {
            propagated = false;
            for (ValidatedDriverRoute route : command.routes()) {
                String driverId = route.driverId();
                if (skippedDrivers.contains(driverId)) {
                    continue;
                }
                String expectedSession = command.sessionIdByDriver().get(driverId);
                String liveSession = activeSessionByDriver.get(driverId);
                List<OpenVisitRow> driverVisits = visitsByDriver.getOrDefault(driverId, List.of());
                Set<String> existingDriverStations = new HashSet<>();
                for (OpenVisitRow v : driverVisits) {
                    if (v.stationId() != null) {
                        existingDriverStations.add(v.stationId());
                    }
                }
                boolean sessionInvalid =
                        expectedSession == null || liveSession == null || !expectedSession.equals(liveSession);
                boolean hasAffectedNewStation = route.visits().stream()
                        .anyMatch(v -> v.placeType() == PlaceType.STATION
                                && v.stationId() != null
                                && routeConflictStations.contains(v.stationId())
                                && !existingDriverStations.contains(v.stationId()));
                if (sessionInvalid || hasAffectedNewStation) {
                    skippedDrivers.add(driverId);
                    propagated = true;
                    if (!sessionInvalid) {
                        preservedStations.addAll(existingDriverStations);
                        routeConflictStations.addAll(existingDriverStations);
                    }
                    for (ValidatedVisit v : route.visits()) {
                        if (v.placeType() == PlaceType.STATION && v.stationId() != null) {
                            routeConflictStations.add(v.stationId());
                        }
                    }
                }
            }

            // 보존 방문(WORKING·P 변동·수동·처리 중 스캔)을 포함한 최종 노선의 적재 한도를 실제 DB 적재량 기준으로 재검증
            List<DriverPlanContext> candidateContexts = new ArrayList<>();
            for (ValidatedDriverRoute route : command.routes()) {
                String driverId = route.driverId();
                if (skippedDrivers.contains(driverId)) {
                    continue;
                }
                String liveSession = activeSessionByDriver.get(driverId);
                if (liveSession == null) {
                    continue;
                }

                List<OpenVisitRow> driverVisits = visitsByDriver.getOrDefault(driverId, List.of());
                DriverPlanContext ctx = buildDriverPlanContext(
                        route,
                        driverId,
                        liveSession,
                        driverVisits,
                        manualTaskVisitIds,
                        lockedPlannedVisitIds,
                        routeConflictStations);

                ActiveDriverRow driverRow = driverRowById.get(driverId);
                boolean hasPreservedVisit = driverVisits.stream().anyMatch(v -> "WORKING".equals(v.status()))
                        || ctx.orderedSlots().stream().anyMatch(s -> s instanceof FixedVisitSlot);
                boolean hasNewPlannedVisit = ctx.orderedSlots().stream().anyMatch(s -> s instanceof PlannedVisitSlot);
                if (driverRow != null
                        && hasPreservedVisit
                        && hasNewPlannedVisit
                        && !isFinalRouteLoadFeasible(driverRow, driverVisits, ctx.orderedSlots(), tasksByVisit)) {
                    skippedDrivers.add(driverId);
                    propagated = true;
                    for (OpenVisitRow v : driverVisits) {
                        if (v.stationId() != null) {
                            preservedStations.add(v.stationId());
                            routeConflictStations.add(v.stationId());
                        }
                    }
                    for (ValidatedVisit v : route.visits()) {
                        if (v.placeType() == PlaceType.STATION && v.stationId() != null) {
                            routeConflictStations.add(v.stationId());
                        }
                    }
                    break;
                }
                candidateContexts.add(ctx);
            }
            if (!propagated) {
                contexts = candidateContexts;
            }
        }

        // 4-0. 기사 간 재배정 시 기존 task_id 유지를 위해 폐기 방문과 재사용 방문에서 빠지는 AUTO 작업을 인계 후보 풀에 등록
        Map<StationWorkKey, Deque<TransferCandidate>> transferPoolByKey = new HashMap<>();
        Set<String> removedReusedTaskIds = new HashSet<>();
        for (DriverPlanContext ctx : contexts) {
            for (OpenVisitRow obsolete : ctx.obsoleteVisits()) {
                boolean isFirstObsolete = obsolete.visitId().equals(ctx.oldFirstPlannedVisitId());
                for (OpenTaskRow ot : tasksByVisit.getOrDefault(obsolete.visitId(), List.of())) {
                    if ("AUTO".equals(ot.origin()) && ot.stationId() != null) {
                        boolean isDestChange = isFirstObsolete
                                && ctx.newFirstStationId() != null
                                && !ot.stationId().equals(ctx.newFirstStationId());
                        transferPoolByKey
                                .computeIfAbsent(
                                        new StationWorkKey(ot.stationId(), TaskWorkType.valueOf(ot.workType())),
                                        k -> new ArrayDeque<>())
                                .addLast(new TransferCandidate(
                                        ot, ctx.driverId(), isDestChange, ctx.newFirstStationId()));
                    }
                }
            }
            for (OrderedSlot slot : ctx.orderedSlots()) {
                if (!(slot instanceof PlannedVisitSlot pslot) || pslot.reusedVisit() == null) {
                    continue;
                }
                Set<String> nextTypes = new HashSet<>();
                for (ValidatedTask vt : pslot.visit().tasks()) {
                    nextTypes.add(vt.workType().name());
                }
                for (OpenTaskRow et :
                        tasksByVisit.getOrDefault(pslot.reusedVisit().visitId(), List.of())) {
                    if ("AUTO".equals(et.origin()) && et.stationId() != null && !nextTypes.contains(et.workType())) {
                        removedReusedTaskIds.add(et.taskId());
                        transferPoolByKey
                                .computeIfAbsent(
                                        new StationWorkKey(et.stationId(), TaskWorkType.valueOf(et.workType())),
                                        k -> new ArrayDeque<>())
                                .addLast(new TransferCandidate(et, ctx.driverId(), false, null));
                    }
                }
            }
        }

        // 각 기사의 신규 슬롯과 인계 후보 매칭 + 2단계에서 배정될 전체 자전거 집합 수집
        Map<String, TransferCandidate> matchedTransferBySlotTaskKey = new HashMap<>();
        Set<String> transferredTaskIds = new HashSet<>();
        Set<String> allPhase2BikeNos = new HashSet<>();
        Map<String, List<String>> reusedBrokenTargetBikes = new HashMap<>();

        for (DriverPlanContext ctx : contexts) {
            for (int slotIdx = 0; slotIdx < ctx.orderedSlots().size(); slotIdx++) {
                OrderedSlot slot = ctx.orderedSlots().get(slotIdx);
                if (!(slot instanceof PlannedVisitSlot pslot)) {
                    continue;
                }
                ValidatedVisit visit = pslot.visit();
                Map<String, OpenTaskRow> existingTasksByType = new HashMap<>();
                if (pslot.reusedVisit() != null) {
                    for (OpenTaskRow et :
                            tasksByVisit.getOrDefault(pslot.reusedVisit().visitId(), List.of())) {
                        existingTasksByType.put(et.workType(), et);
                    }
                }
                for (ValidatedTask task : visit.tasks()) {
                    if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                        allPhase2BikeNos.addAll(task.bikeNos());
                    }
                    OpenTaskRow existingTask =
                            existingTasksByType.get(task.workType().name());
                    if (existingTask != null) {
                        if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                            reusedBrokenTargetBikes.put(existingTask.taskId(), task.bikeNos());
                        }
                    } else if (visit.stationId() != null) {
                        StationWorkKey swKey = new StationWorkKey(visit.stationId(), task.workType());
                        Deque<TransferCandidate> candidates = transferPoolByKey.get(swKey);
                        if (candidates != null && !candidates.isEmpty()) {
                            TransferCandidate matched = candidates.pollFirst();
                            transferredTaskIds.add(matched.task().taskId());
                            matchedTransferBySlotTaskKey.put(
                                    slotTaskKey(
                                            ctx.driverId(),
                                            slotIdx,
                                            task.workType().name()),
                                    matched);
                        }
                    }
                }
            }
        }

        // 4-1. 1단계(전체 기사 공통): 모든 제거 대상 PENDING task_bike 일괄 해제 + 폐기 방문·미인계 작업 취소
        // (1) 재사용 BROKEN_RECOVER 작업에서 빠질 자전거 및 재사용 방문에서 제거되는 작업의 자전거 선해제
        for (Map.Entry<String, List<String>> entry : reusedBrokenTargetBikes.entrySet()) {
            releaseRemovedBikes(entry.getKey(), entry.getValue(), now);
        }
        for (String removedTaskId : removedReusedTaskIds) {
            releasePendingBikes(removedTaskId, now);
        }
        // (2) 미배정 AUTO 작업이 잡고 있던 자전거 중 이번 회차에 배정될 자전거 선해제
        if (!allPhase2BikeNos.isEmpty()) {
            for (Deque<OpenTaskRow> deque : unassignedAutoByKey.values()) {
                for (OpenTaskRow ut : deque) {
                    if ("BROKEN_RECOVER".equals(ut.workType())) {
                        releaseSpecificBikes(ut.taskId(), allPhase2BikeNos, now);
                    }
                }
            }
        }
        // (3) 폐기 방문의 모든 작업 자전거 선해제 및 미인계 작업 취소(인계 작업은 2단계에서 새 방문으로 이동)
        Set<String> canceledObsoleteVisitIds = new HashSet<>();
        for (DriverPlanContext ctx : contexts) {
            for (OpenVisitRow obsolete : ctx.obsoleteVisits()) {
                int canceled = jdbc.sql("""
                        update visit
                           set status = 'CANCELED',
                               closed_at = :now,
                               close_reason = 'NOT_NEEDED'
                         where visit_id = :visitId
                           and status = 'PLANNED'
                           and not exists (select 1 from scan s where s.visit_id = visit.visit_id and s.status = 'PROCESSING')
                           and not exists (select 1 from not_found_report nf where nf.visit_id = visit.visit_id and nf.status = 'PROCESSING')
                        """)
                        .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("visitId", obsolete.visitId())
                        .update();
                if (canceled != 1) {
                    continue;
                }
                canceledObsoleteVisitIds.add(obsolete.visitId());

                boolean isFirstObsolete = obsolete.visitId().equals(ctx.oldFirstPlannedVisitId());
                for (OpenTaskRow ot : tasksByVisit.getOrDefault(obsolete.visitId(), List.of())) {
                    releasePendingBikes(ot.taskId(), now);
                    if (transferredTaskIds.contains(ot.taskId())) {
                        // 2단계에서 새 기사의 방문으로 visit_id를 옮기며 동일 assign_seq로 RELEASE/ASSIGN을 기록한다.
                        continue;
                    }
                    long nextSeq = ot.assignSeq() + 1L;
                    jdbc.sql("""
                            update visit_task
                               set status = 'CANCELED',
                                   closed_at = :now,
                                   assign_seq = :nextSeq
                             where task_id = :taskId
                               and status = 'OPEN'
                            """)
                            .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                            .param("nextSeq", nextSeq)
                            .param("taskId", ot.taskId())
                            .update();

                    boolean isDestinationChange = isFirstObsolete
                            && ot.stationId() != null
                            && ctx.newFirstStationId() != null
                            && !ot.stationId().equals(ctx.newFirstStationId());
                    String changeType = isDestinationChange ? "DESTINATION" : "RELEASE";
                    recordChangeAndAlert(
                            ot.taskId(),
                            nextSeq,
                            ctx.driverId(),
                            changeType,
                            "AUTO",
                            newPlanVersion,
                            isDestinationChange ? null : ot.assignedQty(),
                            null,
                            ot.stationId(),
                            isDestinationChange ? ctx.newFirstStationId() : null,
                            now,
                            validUntil);
                    alertCount++;
                }
            }
        }

        // 4-2. 2단계(전체 기사 공통): 상대 순서에 맞춰 visit_seq 갱신, 방문 삽입/재사용, 작업 인계·갱신·신규 및 task_bike 동기화
        for (DriverPlanContext ctx : contexts) {
            int nextSeq = ctx.maxWorkingSeq();
            for (int slotIdx = 0; slotIdx < ctx.orderedSlots().size(); slotIdx++) {
                nextSeq++;
                OrderedSlot slot = ctx.orderedSlots().get(slotIdx);
                if (slot instanceof FixedVisitSlot fixedSlot) {
                    OpenVisitRow fixed = fixedSlot.existingVisit();
                    if (fixed.visitSeq() != nextSeq) {
                        jdbc.sql("""
                                update visit
                                   set visit_seq = :visitSeq
                                 where visit_id = :visitId
                                   and status = 'PLANNED'
                                """)
                                .param("visitSeq", nextSeq)
                                .param("visitId", fixed.visitId())
                                .update();
                    }
                    continue;
                }

                PlannedVisitSlot pslot = (PlannedVisitSlot) slot;
                ValidatedVisit visit = pslot.visit();
                OpenVisitRow existing = pslot.reusedVisit();
                String visitId;
                if (existing != null) {
                    visitId = existing.visitId();
                    jdbc.sql("""
                            update visit
                               set visit_seq = :visitSeq,
                                   eta_at = :etaAt,
                                   is_arrival_protected = :protected,
                                   plan_version = :planVersion
                             where visit_id = :visitId
                               and status = 'PLANNED'
                            """)
                            .param("visitSeq", nextSeq)
                            .param("etaAt", visit.etaAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                            .param("protected", visit.arrivalProtected())
                            .param("planVersion", newPlanVersion)
                            .param("visitId", visitId)
                            .update();
                } else {
                    visitId = numbers.next();
                    jdbc.sql("""
                            insert into visit(
                                visit_id, driver_id, session_id, center_id, place_type, station_id,
                                visit_seq, status, origin, is_arrival_protected, eta_at, plan_version
                            )
                            values (
                                :visitId, :driverId, :sessionId, :centerId, :placeType, :stationId,
                                :visitSeq, 'PLANNED', 'AUTO', :protected, :etaAt, :planVersion
                            )
                            """)
                            .param("visitId", visitId)
                            .param("driverId", ctx.driverId())
                            .param("sessionId", ctx.sessionId())
                            .param("centerId", centerId)
                            .param("placeType", visit.placeType().name())
                            .param("stationId", visit.stationId())
                            .param("visitSeq", nextSeq)
                            .param("protected", visit.arrivalProtected())
                            .param("etaAt", visit.etaAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                            .param("planVersion", newPlanVersion)
                            .update();
                }
                assignedVisitCount++;

                Map<String, OpenTaskRow> existingTasksByType = new HashMap<>();
                if (existing != null) {
                    for (OpenTaskRow et : tasksByVisit.getOrDefault(existing.visitId(), List.of())) {
                        existingTasksByType.put(et.workType(), et);
                    }
                }

                Set<String> keptTaskTypes = new HashSet<>();
                for (ValidatedTask task : visit.tasks()) {
                    String workType = task.workType().name();
                    keptTaskTypes.add(workType);
                    String appliedRule = resolveAppliedRule(task.workType(), visit.stationId(), command);
                    OpenTaskRow existingTask = existingTasksByType.get(workType);

                    if (existingTask != null) {
                        int newAssignedQty = existingTask.doneQty() + task.quantity();
                        if (newAssignedQty != existingTask.assignedQty()) {
                            long taskAssignSeq = existingTask.assignSeq() + 1L;
                            jdbc.sql("""
                                    update visit_task
                                       set assigned_qty = :assignedQty,
                                           priority = :priority,
                                           applied_rule = :appliedRule,
                                           assign_seq = :assignSeq
                                     where task_id = :taskId
                                       and status = 'OPEN'
                                    """)
                                    .param("assignedQty", newAssignedQty)
                                    .param("priority", task.priority())
                                    .param("appliedRule", appliedRule)
                                    .param("assignSeq", taskAssignSeq)
                                    .param("taskId", existingTask.taskId())
                                    .update();
                            recordChangeAndAlert(
                                    existingTask.taskId(),
                                    taskAssignSeq,
                                    ctx.driverId(),
                                    "QUANTITY",
                                    "AUTO",
                                    newPlanVersion,
                                    existingTask.assignedQty(),
                                    newAssignedQty,
                                    visit.stationId(),
                                    visit.stationId(),
                                    now,
                                    validUntil);
                            alertCount++;
                        } else if (existingTask.priority() != task.priority()
                                || !Objects.equals(existingTask.appliedRule(), appliedRule)) {
                            jdbc.sql("""
                                    update visit_task
                                       set priority = :priority,
                                           applied_rule = :appliedRule
                                     where task_id = :taskId
                                       and status = 'OPEN'
                                    """)
                                    .param("priority", task.priority())
                                    .param("appliedRule", appliedRule)
                                    .param("taskId", existingTask.taskId())
                                    .update();
                        }
                        if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                            syncTaskBikes(existingTask.taskId(), task.bikeNos(), command.reportByBikeNo(), now);
                        }
                        continue;
                    }

                    // 기사 간 재배정: 기존 task_id 유지 + 동일 assign_seq로 이전 기사 RELEASE/DESTINATION 및 새 기사 ASSIGN
                    TransferCandidate transfer =
                            matchedTransferBySlotTaskKey.get(slotTaskKey(ctx.driverId(), slotIdx, workType));
                    if (transfer != null
                            && ((transfer.task().visitId() != null
                                            && canceledObsoleteVisitIds.contains(
                                                    transfer.task().visitId()))
                                    || removedReusedTaskIds.contains(
                                            transfer.task().taskId()))) {
                        OpenTaskRow ot = transfer.task();
                        int newAssignedQty = ot.doneQty() + task.quantity();
                        long nextAssignSeq = ot.assignSeq() + 1L;
                        jdbc.sql("""
                                update visit_task
                                   set visit_id = :visitId,
                                       assigned_qty = :assignedQty,
                                       priority = :priority,
                                       applied_rule = :appliedRule,
                                       assign_seq = :assignSeq,
                                       unassigned_reason = null
                                 where task_id = :taskId
                                   and status = 'OPEN'
                                """)
                                .param("visitId", visitId)
                                .param("assignedQty", newAssignedQty)
                                .param("priority", task.priority())
                                .param("appliedRule", appliedRule)
                                .param("assignSeq", nextAssignSeq)
                                .param("taskId", ot.taskId())
                                .update();

                        String fromChangeType = transfer.isDestinationChange() ? "DESTINATION" : "RELEASE";
                        recordChangeAndAlert(
                                ot.taskId(),
                                nextAssignSeq,
                                transfer.fromDriverId(),
                                fromChangeType,
                                "AUTO",
                                newPlanVersion,
                                transfer.isDestinationChange() ? null : ot.assignedQty(),
                                null,
                                ot.stationId(),
                                transfer.isDestinationChange() ? transfer.newFirstStationId() : null,
                                now,
                                validUntil);
                        recordChangeAndAlert(
                                ot.taskId(),
                                nextAssignSeq,
                                ctx.driverId(),
                                "ASSIGN",
                                "AUTO",
                                newPlanVersion,
                                null,
                                newAssignedQty,
                                null,
                                visit.stationId(),
                                now,
                                validUntil);
                        alertCount += 2;
                        if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                            syncTaskBikes(ot.taskId(), task.bikeNos(), command.reportByBikeNo(), now);
                        }
                        continue;
                    }

                    OpenTaskRow reusableUnassigned =
                            pollUnassigned(unassignedAutoByKey, visit.stationId(), task.workType());
                    if (reusableUnassigned != null) {
                        int newAssignedQty = reusableUnassigned.doneQty() + task.quantity();
                        // 한 번도 배정된 적 없는 미배정 작업(assign_seq = 0)의 첫 배정은 알림 생략(API 명세서 4.3)
                        boolean isFirstAssignment = reusableUnassigned.assignSeq() == 0L;
                        long taskAssignSeq = isFirstAssignment ? 0L : reusableUnassigned.assignSeq() + 1L;
                        jdbc.sql("""
                                update visit_task
                                   set visit_id = :visitId,
                                       assigned_qty = :assignedQty,
                                       priority = :priority,
                                       applied_rule = :appliedRule,
                                       assign_seq = :assignSeq,
                                       unassigned_reason = null
                                 where task_id = :taskId
                                   and status = 'OPEN'
                                """)
                                .param("visitId", visitId)
                                .param("assignedQty", newAssignedQty)
                                .param("priority", task.priority())
                                .param("appliedRule", appliedRule)
                                .param("assignSeq", taskAssignSeq)
                                .param("taskId", reusableUnassigned.taskId())
                                .update();
                        if (!isFirstAssignment) {
                            String cause = "COOLDOWN".equals(reusableUnassigned.unassignedReason()) ? "SKIP" : "AUTO";
                            recordChangeAndAlert(
                                    reusableUnassigned.taskId(),
                                    taskAssignSeq,
                                    ctx.driverId(),
                                    "ASSIGN",
                                    cause,
                                    newPlanVersion,
                                    null,
                                    newAssignedQty,
                                    null,
                                    visit.stationId(),
                                    now,
                                    validUntil);
                            alertCount++;
                        }
                        if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                            syncTaskBikes(reusableUnassigned.taskId(), task.bikeNos(), command.reportByBikeNo(), now);
                        }
                    } else {
                        // 첫 배정(assign_seq = 0): EV-FOP-03 발행하지 않음(API 명세서 4.3)
                        String taskId = numbers.next();
                        jdbc.sql("""
                                insert into visit_task(
                                    task_id, center_id, station_id, work_type, visit_id, status,
                                    assigned_qty, done_qty, priority, applied_rule, origin, assign_seq
                                )
                                values (
                                    :taskId, :centerId, :stationId, :workType, :visitId, 'OPEN',
                                    :assignedQty, 0, :priority, :appliedRule, 'AUTO', 0
                                )
                                """)
                                .param("taskId", taskId)
                                .param("centerId", centerId)
                                .param("stationId", visit.stationId())
                                .param("workType", workType)
                                .param("visitId", visitId)
                                .param("assignedQty", task.quantity())
                                .param("priority", task.priority())
                                .param("appliedRule", appliedRule)
                                .update();
                        if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                            syncTaskBikes(taskId, task.bikeNos(), command.reportByBikeNo(), now);
                        }
                    }
                }

                // 기존 방문에 남아 있던 불필요 AUTO 작업 유형 취소 + 해제 알림(타 기사로 인계된 작업은 제외)
                if (existing != null) {
                    for (OpenTaskRow et : tasksByVisit.getOrDefault(existing.visitId(), List.of())) {
                        if (!keptTaskTypes.contains(et.workType())
                                && "AUTO".equals(et.origin())
                                && !transferredTaskIds.contains(et.taskId())) {
                            long taskAssignSeq = et.assignSeq() + 1L;
                            jdbc.sql("""
                                    update visit_task
                                       set status = 'CANCELED',
                                           closed_at = :now,
                                           assign_seq = :assignSeq
                                     where task_id = :taskId
                                       and status = 'OPEN'
                                    """)
                                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                                    .param("assignSeq", taskAssignSeq)
                                    .param("taskId", et.taskId())
                                    .update();
                            releasePendingBikes(et.taskId(), now);
                            recordChangeAndAlert(
                                    et.taskId(),
                                    taskAssignSeq,
                                    ctx.driverId(),
                                    "RELEASE",
                                    "AUTO",
                                    newPlanVersion,
                                    et.assignedQty(),
                                    null,
                                    et.stationId(),
                                    null,
                                    now,
                                    validUntil);
                            alertCount++;
                        }
                    }
                }
            }

            // D-FOP-37: 직전 확정 계획에서 실제 적용한 예정 출발 시각을 세션에 반영(현재 시각 기준이면 null)
            if (ctx.appliedScheduledDepartureAt() != null) {
                jdbc.sql("""
                        update driver_session
                           set last_plan_departure_at = case
                               when scheduled_departure_at = :departureAt then :departureAt
                               else null
                           end
                         where session_id = :sessionId
                           and status = 'ACTIVE'
                        """)
                        .param("departureAt", ctx.appliedScheduledDepartureAt(), Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("sessionId", ctx.sessionId())
                        .update();
            } else {
                jdbc.sql("""
                        update driver_session
                           set last_plan_departure_at = null
                         where session_id = :sessionId
                           and status = 'ACTIVE'
                        """).param("sessionId", ctx.sessionId()).update();
            }
        }

        // 5. 미배정 작업 저장(ERD 3.17·API 코드 정합: NO_DRIVER, CAPACITY, TIME_LIMIT, COOLDOWN)
        Map<StationWorkKey, UnassignedAggregate> unassignedByKey = new LinkedHashMap<>();
        for (DroppedTask d : command.droppedTasks()) {
            if (preservedStations.contains(d.stationId())) {
                continue;
            }
            String erdReason = validateErdReason(d.erdReason());
            StationWorkKey key = new StationWorkKey(d.stationId(), d.workType());
            unassignedByKey.merge(
                    key,
                    new UnassignedAggregate(d.quantity(), d.priority(), erdReason),
                    (a, b) -> new UnassignedAggregate(
                            a.quantity() + b.quantity(), Math.min(a.priority(), b.priority()), a.erdReason()));
        }

        // 건너뛴 기사의 신규 대여소 작업은 유실되지 않도록 CAPACITY 미배정 후보에 합산한다.
        // 동일 대여소에 보존된 AUTO PLANNED 배정량이 있으면 아래 routeConflictStations 차감에서 자동 제외된다.
        for (ValidatedDriverRoute route : command.routes()) {
            if (!skippedDrivers.contains(route.driverId())) {
                continue;
            }
            for (ValidatedVisit v : route.visits()) {
                if (v.placeType() != PlaceType.STATION || v.stationId() == null) {
                    continue;
                }
                if (preservedStations.contains(v.stationId())) {
                    continue;
                }
                for (ValidatedTask t : v.tasks()) {
                    if (t.workType() == TaskWorkType.CENTER_UNLOAD) {
                        continue;
                    }
                    StationWorkKey key = new StationWorkKey(v.stationId(), t.workType());
                    unassignedByKey.merge(
                            key,
                            new UnassignedAggregate(t.quantity(), t.priority(), "CAPACITY"),
                            (a, b) -> new UnassignedAggregate(
                                    a.quantity() + b.quantity(), Math.min(a.priority(), b.priority()), a.erdReason()));
                }
            }
        }

        int unassignedQty = 0;
        for (Map.Entry<StationWorkKey, UnassignedAggregate> entry : unassignedByKey.entrySet()) {
            StationWorkKey key = entry.getKey();
            UnassignedAggregate agg = entry.getValue();
            int effectiveQty = agg.quantity();
            if (routeConflictStations.contains(key.stationId())) {
                // MANUAL·WORKING 보존량은 후보 생성 단계에서 이미 차감되므로, 확정 시 보존된 AUTO PLANNED 잔여량만 차감한다.
                int retainedAutoPlanned = queryRetainedAutoPlannedPendingQty(centerId, key.stationId(), key.workType());
                effectiveQty = Math.max(0, effectiveQty - retainedAutoPlanned);
                if (effectiveQty == 0) {
                    continue;
                }
            }
            unassignedQty += effectiveQty;
            String appliedRule = resolveAppliedRule(key.workType(), key.stationId(), command);
            OpenTaskRow existingUnassigned = pollUnassigned(unassignedAutoByKey, key.stationId(), key.workType());
            if (existingUnassigned != null) {
                jdbc.sql("""
                        update visit_task
                           set assigned_qty = :assignedQty,
                               priority = :priority,
                               applied_rule = :appliedRule,
                               unassigned_reason = :reason
                         where task_id = :taskId
                           and status = 'OPEN'
                           and visit_id is null
                        """)
                        .param("assignedQty", existingUnassigned.doneQty() + effectiveQty)
                        .param("priority", agg.priority())
                        .param("appliedRule", appliedRule)
                        .param("reason", agg.erdReason())
                        .param("taskId", existingUnassigned.taskId())
                        .update();
            } else {
                String taskId = numbers.next();
                jdbc.sql("""
                        insert into visit_task(
                            task_id, center_id, station_id, work_type, visit_id, status,
                            assigned_qty, done_qty, priority, applied_rule, origin, assign_seq, unassigned_reason
                        )
                        values (
                            :taskId, :centerId, :stationId, :workType, null, 'OPEN',
                            :assignedQty, 0, :priority, :appliedRule, 'AUTO', 0, :reason
                        )
                        """)
                        .param("taskId", taskId)
                        .param("centerId", centerId)
                        .param("stationId", key.stationId())
                        .param("workType", key.workType().name())
                        .param("assignedQty", effectiveQty)
                        .param("priority", agg.priority())
                        .param("appliedRule", appliedRule)
                        .param("reason", agg.erdReason())
                        .update();
            }
        }

        // 5-2. 필요 해소로 더 이상 배정/미배정 목록에 없는 이전 회차 미배정 AUTO 작업 정리
        // (보류된 기사의 새 노선에 포함된 대여소도 routeConflictStations로 보호해 건너뛴 미배정 작업이 취소되지 않게 한다)
        for (Map.Entry<StationWorkKey, Deque<OpenTaskRow>> entry : unassignedAutoByKey.entrySet()) {
            if (routeConflictStations.contains(entry.getKey().stationId())) {
                continue;
            }
            for (OpenTaskRow stale : entry.getValue()) {
                jdbc.sql("""
                        update visit_task
                           set status = 'CANCELED',
                               closed_at = :now
                         where task_id = :taskId
                           and status = 'OPEN'
                           and visit_id is null
                        """)
                        .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("taskId", stale.taskId())
                        .update();
                releasePendingBikes(stale.taskId(), now);
            }
        }

        // 6. 센터 계획 버전·확정 시각·재계산 반영 순번 갱신 (ERD 3.9)
        if (command.handledRecalcSeq() != null) {
            jdbc.sql("""
                    update center_state
                       set plan_version = :newPlanVersion,
                           plan_confirmed_at = :now,
                           recalc_done_seq = least(recalc_requested_seq, greatest(recalc_done_seq, :handledRecalcSeq))
                     where center_id = :centerId
                    """)
                    .param("newPlanVersion", newPlanVersion)
                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("handledRecalcSeq", command.handledRecalcSeq())
                    .param("centerId", centerId)
                    .update();
        } else {
            jdbc.sql("""
                    update center_state
                       set plan_version = :newPlanVersion,
                           plan_confirmed_at = :now
                     where center_id = :centerId
                    """)
                    .param("newPlanVersion", newPlanVersion)
                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("centerId", centerId)
                    .update();
        }

        return new CommitResult(
                CommitStatus.COMMITTED,
                newPlanVersion,
                now,
                assignedVisitCount,
                unassignedQty,
                alertCount,
                preservedStations);
    }

    private void recordChangeAndAlert(
            String taskId,
            long assignSeq,
            String driverId,
            String changeType,
            String cause,
            long planVersion,
            @Nullable Integer oldQty,
            @Nullable Integer newQty,
            @Nullable String oldStationId,
            @Nullable String newStationId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil) {
        jdbc.sql("""
                insert into task_assignment_change(
                    task_id, assign_seq, driver_id, change_type, cause,
                    old_qty, new_qty, old_station_id, new_station_id,
                    plan_version, valid_until, occurred_at
                )
                values (
                    :taskId, :assignSeq, :driverId, :changeType, :cause,
                    :oldQty, :newQty, :oldStationId, :newStationId,
                    :planVersion, :validUntil, :occurredAt
                )
                """)
                .param("taskId", taskId)
                .param("assignSeq", assignSeq)
                .param("driverId", driverId)
                .param("changeType", changeType)
                .param("cause", cause)
                .param("oldQty", oldQty)
                .param("newQty", newQty)
                .param("oldStationId", oldStationId)
                .param("newStationId", newStationId)
                .param("planVersion", planVersion)
                .param("validUntil", validUntil, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("occurredAt", occurredAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        alerts.record(new ChangeAlert(
                taskId,
                assignSeq,
                driverId,
                changeType,
                cause,
                planVersion,
                oldQty,
                newQty,
                oldStationId,
                newStationId,
                occurredAt,
                validUntil));
    }

    private void releasePendingBikes(String taskId, OffsetDateTime now) {
        jdbc.sql("""
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :now
                 where task_id = :taskId
                   and status = 'PENDING'
                """)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("taskId", taskId)
                .update();
    }

    private void releaseRemovedBikes(String taskId, List<String> keepBikeNos, OffsetDateTime now) {
        if (keepBikeNos.isEmpty()) {
            releasePendingBikes(taskId, now);
            return;
        }
        jdbc.sql("""
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :now
                 where task_id = :taskId
                   and status = 'PENDING'
                   and bike_no not in (:bikes)
                """)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("taskId", taskId)
                .param("bikes", keepBikeNos)
                .update();
    }

    private void releaseSpecificBikes(String taskId, Set<String> bikeNos, OffsetDateTime now) {
        jdbc.sql("""
                update task_bike
                   set status = 'RELEASED',
                       closed_at = :now
                 where task_id = :taskId
                   and status = 'PENDING'
                   and bike_no in (:bikes)
                """)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("taskId", taskId)
                .param("bikes", bikeNos)
                .update();
    }

    private void syncTaskBikes(
            String taskId, List<String> targetBikeNos, Map<String, BikeReportInfo> reportByBikeNo, OffsetDateTime now) {
        if (targetBikeNos.isEmpty()) {
            releasePendingBikes(taskId, now);
            return;
        }
        releaseRemovedBikes(taskId, targetBikeNos, now);

        for (String bikeNo : targetBikeNos) {
            BikeReportInfo info = reportByBikeNo.get(bikeNo);
            jdbc.sql("""
                    insert into task_bike(task_id, bike_no, report_id, report_summary, status)
                    select :taskId, :bikeNo, :reportId, :reportSummary, 'PENDING'
                     where not exists (
                         select 1 from task_bike b where b.bike_no = :bikeNo and b.status = 'PENDING'
                     )
                    on conflict (task_id, bike_no) do update
                       set status = 'PENDING',
                           closed_at = null,
                           report_id = coalesce(excluded.report_id, task_bike.report_id),
                           report_summary = coalesce(excluded.report_summary, task_bike.report_summary)
                     where task_bike.status = 'RELEASED'
                       and not exists (
                           select 1 from task_bike b where b.bike_no = excluded.bike_no and b.status = 'PENDING'
                       )
                    """)
                    .param("taskId", taskId)
                    .param("bikeNo", bikeNo)
                    .param("reportId", info != null ? info.reportId() : null)
                    .param("reportSummary", info != null ? info.reportSummary() : null)
                    .update();
        }
    }

    private static @Nullable OpenTaskRow pollUnassigned(
            Map<StationWorkKey, Deque<OpenTaskRow>> unassignedByKey,
            @Nullable String stationId,
            TaskWorkType workType) {
        if (stationId == null) {
            return null;
        }
        Deque<OpenTaskRow> deque = unassignedByKey.get(new StationWorkKey(stationId, workType));
        return deque != null ? deque.pollFirst() : null;
    }

    private static @Nullable String resolveAppliedRule(
            TaskWorkType workType, @Nullable String stationId, CommitCommand command) {
        if (stationId == null || (workType != TaskWorkType.NORMAL_COLLECT && workType != TaskWorkType.NORMAL_DEPLOY)) {
            return null;
        }
        String rule = command.appliedRuleByStation().get(stationId);
        if ("AI_TARGET".equals(rule) || "LEGACY_RULE".equals(rule)) {
            return rule;
        }
        return null;
    }

    private static String validateErdReason(String reason) {
        if (!ALLOWED_ERD_REASONS.contains(reason)) {
            throw new IllegalArgumentException("unsupported ERD unassigned_reason: " + reason);
        }
        return reason;
    }

    private static String visitMatchKey(String placeType, @Nullable String stationId) {
        return placeType + ":" + (stationId != null ? stationId : "");
    }

    private static @Nullable Integer existingSeqOf(OrderedSlot slot) {
        if (slot instanceof FixedVisitSlot f) {
            return f.existingVisit().visitSeq();
        }
        OpenVisitRow reused = ((PlannedVisitSlot) slot).reusedVisit();
        return reused != null ? reused.visitSeq() : null;
    }

    private static String slotTaskKey(String driverId, int slotIdx, String workType) {
        return driverId + "#" + slotIdx + "#" + workType;
    }

    private int queryRetainedAutoPlannedPendingQty(String centerId, String stationId, TaskWorkType workType) {
        Integer pending = jdbc.sql("""
                select coalesce(sum(greatest(0, vt.assigned_qty - vt.done_qty)), 0)
                  from visit_task vt
                  join visit v on v.visit_id = vt.visit_id
                 where vt.center_id = :centerId
                   and vt.station_id = :stationId
                   and vt.work_type = :workType
                   and vt.status = 'OPEN'
                   and vt.origin = 'AUTO'
                   and v.status = 'PLANNED'
                """)
                .param("centerId", centerId)
                .param("stationId", stationId)
                .param("workType", workType.name())
                .query(Integer.class)
                .single();
        return pending != null ? pending : 0;
    }

    private static DriverPlanContext buildDriverPlanContext(
            ValidatedDriverRoute route,
            String driverId,
            String liveSession,
            List<OpenVisitRow> driverVisits,
            Set<String> manualTaskVisitIds,
            Set<String> lockedPlannedVisitIds,
            Set<String> routeConflictStations) {
        List<OpenVisitRow> workingVisits = new ArrayList<>();
        List<OpenVisitRow> fixedPlannedVisits = new ArrayList<>();
        List<OpenVisitRow> replaceablePlanned = new ArrayList<>();

        for (OpenVisitRow v : driverVisits) {
            if ("WORKING".equals(v.status())) {
                workingVisits.add(v);
            } else if ("MANUAL".equals(v.origin())
                    || manualTaskVisitIds.contains(v.visitId())
                    || lockedPlannedVisitIds.contains(v.visitId())
                    || (v.stationId() != null && routeConflictStations.contains(v.stationId()))) {
                fixedPlannedVisits.add(v);
            } else if ("PLANNED".equals(v.status()) && "AUTO".equals(v.origin())) {
                replaceablePlanned.add(v);
            }
        }

        workingVisits.sort(Comparator.comparingInt(OpenVisitRow::visitSeq));
        fixedPlannedVisits.sort(Comparator.comparingInt(OpenVisitRow::visitSeq));
        replaceablePlanned.sort(Comparator.comparingInt(OpenVisitRow::visitSeq));
        int maxWorkingSeq =
                workingVisits.stream().mapToInt(OpenVisitRow::visitSeq).max().orElse(0);

        Set<String> workingStations = new HashSet<>();
        for (OpenVisitRow w : workingVisits) {
            if (w.stationId() != null) {
                workingStations.add(w.stationId());
            }
        }
        Map<String, OpenVisitRow> fixedPlannedByStation = new HashMap<>();
        for (OpenVisitRow f : fixedPlannedVisits) {
            if (f.stationId() != null) {
                fixedPlannedByStation.putIfAbsent(f.stationId(), f);
            }
        }

        String oldFirstPlannedVisitId = replaceablePlanned.stream()
                .filter(v -> "STATION".equals(v.placeType()) && v.stationId() != null)
                .map(OpenVisitRow::visitId)
                .findFirst()
                .orElse(null);

        Map<String, Deque<OpenVisitRow>> reusablePool = new HashMap<>();
        for (OpenVisitRow v : replaceablePlanned) {
            reusablePool
                    .computeIfAbsent(visitMatchKey(v.placeType(), v.stationId()), k -> new ArrayDeque<>())
                    .addLast(v);
        }

        List<OrderedSlot> orderedSlots = new ArrayList<>();
        Set<String> placedFixedVisitIds = new HashSet<>();
        Set<String> keptReplaceableVisitIds = new HashSet<>();

        for (ValidatedVisit v : route.visits()) {
            if (v.placeType() == PlaceType.STATION && v.stationId() != null) {
                if (workingStations.contains(v.stationId())) {
                    continue;
                }
                OpenVisitRow fixed = fixedPlannedByStation.get(v.stationId());
                if (fixed != null) {
                    if (placedFixedVisitIds.add(fixed.visitId())) {
                        orderedSlots.add(new FixedVisitSlot(fixed));
                    }
                    continue;
                }
            }
            Deque<OpenVisitRow> pool =
                    reusablePool.get(visitMatchKey(v.placeType().name(), v.stationId()));
            OpenVisitRow reused = pool != null ? pool.pollFirst() : null;
            if (reused != null) {
                keptReplaceableVisitIds.add(reused.visitId());
            }
            orderedSlots.add(new PlannedVisitSlot(v, reused));
        }

        for (OpenVisitRow fixed : fixedPlannedVisits) {
            if (placedFixedVisitIds.contains(fixed.visitId())) {
                continue;
            }
            int insertAt = 0;
            for (int i = 0; i < orderedSlots.size(); i++) {
                Integer existingSeq = existingSeqOf(orderedSlots.get(i));
                if (existingSeq != null && existingSeq < fixed.visitSeq()) {
                    insertAt = i + 1;
                }
            }
            orderedSlots.add(insertAt, new FixedVisitSlot(fixed));
            placedFixedVisitIds.add(fixed.visitId());
        }

        List<OpenVisitRow> obsoleteVisits = replaceablePlanned.stream()
                .filter(v -> !keptReplaceableVisitIds.contains(v.visitId()))
                .toList();

        String newFirstStationId = orderedSlots.stream()
                .map(slot -> {
                    if (slot instanceof FixedVisitSlot f) {
                        return f.existingVisit().stationId();
                    }
                    ValidatedVisit pv = ((PlannedVisitSlot) slot).visit();
                    return pv.placeType() == PlaceType.STATION ? pv.stationId() : null;
                })
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        return new DriverPlanContext(
                driverId,
                liveSession,
                route.appliedScheduledDepartureAt(),
                maxWorkingSeq,
                orderedSlots,
                obsoleteVisits,
                oldFirstPlannedVisitId,
                newFirstStationId);
    }

    private static boolean isFinalRouteLoadFeasible(
            ActiveDriverRow driverRow,
            List<OpenVisitRow> driverVisits,
            List<OrderedSlot> orderedSlots,
            Map<String, List<OpenTaskRow>> tasksByVisit) {
        int normalLoad = driverRow.normalLoad();
        int brokenLoad = driverRow.brokenLoad();

        List<OpenVisitRow> workingVisits = driverVisits.stream()
                .filter(v -> "WORKING".equals(v.status()))
                .sorted(Comparator.comparingInt(OpenVisitRow::visitSeq))
                .toList();
        for (OpenVisitRow w : workingVisits) {
            if ("CENTER".equals(w.placeType())) {
                brokenLoad = 0;
                continue;
            }
            for (OpenTaskRow t : tasksByVisit.getOrDefault(w.visitId(), List.of())) {
                int rem = Math.max(0, t.assignedQty() - t.doneQty());
                if ("NORMAL_COLLECT".equals(t.workType())) {
                    normalLoad += rem;
                } else if ("NORMAL_DEPLOY".equals(t.workType())) {
                    normalLoad -= rem;
                } else if ("BROKEN_RECOVER".equals(t.workType())) {
                    brokenLoad += rem;
                } else if ("CENTER_UNLOAD".equals(t.workType())) {
                    brokenLoad = 0;
                }
            }
            if (normalLoad < 0 || normalLoad + brokenLoad > MAX_TRUCK_CAPACITY) {
                return false;
            }
        }

        for (OrderedSlot slot : orderedSlots) {
            if (slot instanceof FixedVisitSlot fixedSlot) {
                OpenVisitRow f = fixedSlot.existingVisit();
                if ("CENTER".equals(f.placeType())) {
                    brokenLoad = 0;
                    continue;
                }
                for (OpenTaskRow t : tasksByVisit.getOrDefault(f.visitId(), List.of())) {
                    int rem = Math.max(0, t.assignedQty() - t.doneQty());
                    if ("NORMAL_COLLECT".equals(t.workType())) {
                        normalLoad += rem;
                    } else if ("NORMAL_DEPLOY".equals(t.workType())) {
                        normalLoad -= rem;
                    } else if ("BROKEN_RECOVER".equals(t.workType())) {
                        brokenLoad += rem;
                    } else if ("CENTER_UNLOAD".equals(t.workType())) {
                        brokenLoad = 0;
                    }
                }
            } else {
                ValidatedVisit pv = ((PlannedVisitSlot) slot).visit();
                if (pv.placeType() == PlaceType.CENTER) {
                    brokenLoad = 0;
                    continue;
                }
                for (ValidatedTask vt : pv.tasks()) {
                    switch (vt.workType()) {
                        case NORMAL_COLLECT -> normalLoad += vt.quantity();
                        case NORMAL_DEPLOY -> normalLoad -= vt.quantity();
                        case BROKEN_RECOVER -> brokenLoad += vt.quantity();
                        case CENTER_UNLOAD -> brokenLoad = 0;
                    }
                }
            }
            if (normalLoad < 0 || normalLoad + brokenLoad > MAX_TRUCK_CAPACITY) {
                return false;
            }
        }
        return true;
    }
}
