package com.moduta.fieldops.application.plan;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.BikeReportInfo;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.CommitCommand;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.CommitResult;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.CommitStatus;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.StationWorkKey;
import com.moduta.fieldops.application.plan.RoutePlanGuard.DriverPreFilterResult;
import com.moduta.fieldops.application.plan.RoutePlanGuard.DroppedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.PostValidationResult;
import com.moduta.fieldops.application.plan.RoutePlanGuard.RoutingParameters;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedDriverRoute;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedVisit;
import com.moduta.fieldops.application.port.PredictionPlanSource;
import com.moduta.fieldops.application.port.PredictionPlanSource.CenterPlanState;
import com.moduta.fieldops.application.port.PredictionPlanSource.StationPlanState;
import com.moduta.fieldops.application.port.RouteSolver;
import com.moduta.fieldops.application.port.RouteSolver.Coordinate;
import com.moduta.fieldops.application.port.RouteSolver.DriverRoute;
import com.moduta.fieldops.application.port.RouteSolver.DriverState;
import com.moduta.fieldops.application.port.RouteSolver.PlaceType;
import com.moduta.fieldops.application.port.RouteSolver.PlannedTask;
import com.moduta.fieldops.application.port.RouteSolver.PlannedVisit;
import com.moduta.fieldops.application.port.RouteSolver.RouteSolveRequest;
import com.moduta.fieldops.application.port.RouteSolver.RouteSolveResult;
import com.moduta.fieldops.application.port.RouteSolver.SolveMode;
import com.moduta.fieldops.application.port.RouteSolver.SolveStatus;
import com.moduta.fieldops.application.port.RouteSolver.TaskNode;
import com.moduta.fieldops.application.port.RouteSolver.TaskWorkType;
import com.moduta.fieldops.application.status.RefreshFieldStatus;
import com.moduta.fieldops.application.status.RefreshFieldStatus.RefreshResult;
import com.moduta.fieldops.domain.judgment.StockJudgmentInput;
import com.moduta.fieldops.domain.judgment.StockJudgmentInput.StockBasis;
import com.moduta.fieldops.domain.judgment.StockJudgmentInput.TruckTargetSnapshot;
import com.moduta.fieldops.domain.judgment.StockJudgmentPolicy;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.AppliedRule;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.Direction;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.RuleReason;
import com.moduta.fieldops.infra.solver.RouteSolverProperties;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-FOP-09 센터별 정기(2시간·10분) 및 수시(RECALC) 재배치 판단·노선 최적화·확정 저장 오케스트레이션. */
@Service
@RequiredArgsConstructor
public class RunCenterJudgment {
    private static final Logger log = LoggerFactory.getLogger(RunCenterJudgment.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final double EARTH_DIAMETER_METERS = 12_742_000.0;
    private static final double ARRIVAL_PROTECTION_METERS = 500.0;
    private static final int BROKEN_PRIORITY = 2;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final DatabaseTime dbTime;
    private final PredictionPlanSource predictionPlanSource;
    private final RefreshFieldStatus refreshFieldStatus;
    private final RouteSolver routeSolver;
    private final CommitCenterRoutePlan commitCenterRoutePlan;
    private final RouteSolverProperties solverProperties;

    public enum JudgmentTrigger {
        PLAN_EVENT,
        TARGET_EVENT,
        DEADLINE,
        RECALC
    }

    public enum JudgmentOutcome {
        COMPLETED,
        ALREADY_CLAIMED,
        TENANT_NOT_OPERATING,
        CENTER_NOT_FOUND,
        DEPARTURE_TIME_MISSING,
        FIELD_STATUS_FAILED,
        SOLVER_FAILED,
        VERSION_CONFLICT
    }

    public record JudgmentRequest(
            String centerId,
            JudgmentTrigger trigger,
            @Nullable OffsetDateTime roundAt,
            boolean refreshFieldStatus,
            @Nullable Long targetRecalcSeq) {
        public static JudgmentRequest forEvent(String centerId, JudgmentTrigger trigger, OffsetDateTime baseAt) {
            return new JudgmentRequest(centerId, trigger, truncateTo10Min(baseAt), true, null);
        }

        public static JudgmentRequest forDeadline(String centerId, OffsetDateTime roundAt) {
            return new JudgmentRequest(centerId, JudgmentTrigger.DEADLINE, truncateTo10Min(roundAt), false, null);
        }

        public static JudgmentRequest forRecalc(String centerId, long targetRecalcSeq) {
            return new JudgmentRequest(centerId, JudgmentTrigger.RECALC, null, false, targetRecalcSeq);
        }
    }

    public record JudgmentResult(
            JudgmentOutcome outcome,
            @Nullable OffsetDateTime roundAt,
            @Nullable String roundResult,
            @Nullable String reason,
            @Nullable Long planVersion,
            int assignedVisitCount,
            int unassignedQty) {}

    private record CenterRow(String centerId, double latitude, double longitude, String useStatus) {}

    private record ClaimOutcome(
            @Nullable JudgmentOutcome stopOutcome,
            @Nullable Coordinate centerLocation,
            boolean needsPredictionRecovery) {}

    private record CenterStateRow(
            @Nullable String currentAiPlanId, long lastPolicySeq, long planVersion, long recalcRequestedSeq) {}

    private record AiPlanRow(
            String aiPlanId, String policyId, long policySeq, OffsetDateTime windowStart, OffsetDateTime windowEnd) {}

    private record StationRow(String stationId, double latitude, double longitude, int rackCount) {}

    private record BasisRow(String stationId, int minQty, int targetQty, int maxQty, boolean policyApplied) {}

    private record TargetRow(
            String stationId,
            String aiPlanId,
            long policySeq,
            String direction,
            @Nullable Integer targetStock,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil) {}

    private record RecoveryRow(
            String bikeNo,
            String stationId,
            @Nullable String reportId,
            @Nullable String reportSummary) {}

    private record ActiveDriverRow(
            String driverId,
            String sessionId,
            int normalLoad,
            int brokenLoad,
            @Nullable Double lastLatitude,
            @Nullable Double lastLongitude,
            @Nullable OffsetDateTime scheduledDepartureAt,
            boolean hasStartedWork) {}

    private record OpenVisitRow(
            String visitId,
            String driverId,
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
            String origin) {}

    private record PendingTaskBikeRow(String taskId, String bikeNo) {}

    private record ExcludedDriverTaskSpec(
            String stationId, TaskWorkType workType, int remainingQty, List<String> bikeNos) {}

    private record ExistingPlannedTaskCandidate(
            String taskId,
            String nodeId,
            TaskWorkType workType,
            int remainingQty,
            int priority,
            boolean holdRule,
            @Nullable Integer requiredQty,
            List<String> validStationBikes) {}

    private record ExistingPlannedVisitCandidate(
            PlaceType placeType,
            @Nullable String stationId,
            @Nullable Coordinate location,
            List<ExistingPlannedTaskCandidate> tasks) {}

    private record ExistingDriverRouteCandidate(
            String driverId, @Nullable TaskNode workingLockedNode, List<ExistingPlannedVisitCandidate> plannedVisits) {}

    private record PlanningSnapshot(
            OffsetDateTime now,
            long planVersion,
            @Nullable Long handledRecalcSeq,
            @Nullable String aiPlanId,
            @Nullable String policyId,
            @Nullable Long policySeq,
            int aiStationCount,
            int legacyStationCount,
            int holdStationCount,
            @Nullable String dominantLegacyReason,
            @Nullable String dominantHoldReason,
            Map<String, String> sessionIdByDriver,
            Map<StationWorkKey, Integer> expectedPendingByStationWorkType,
            Map<String, String> appliedRuleByStation,
            Map<String, BikeReportInfo> reportByBikeNo,
            List<DriverState> drivers,
            List<TaskNode> tasks,
            Map<String, List<TaskNode>> tailNodesByDriver,
            Map<String, String> workingStationByDriver,
            Map<String, Set<String>> workingNodeIdsByDriver,
            Set<String> manualWorkingLockedNodeIds,
            Map<String, List<String>> bikeNosByNodeId,
            Map<String, Integer> priorityByNodeId,
            Map<String, List<ExcludedDriverTaskSpec>> uncoveredHeadTasksByDriver,
            List<ExistingDriverRouteCandidate> existingRouteCandidates,
            Map<StationWorkKey, Integer> nonRoutePreservedAssignedByKey,
            Map<StationWorkKey, Integer> totalDemandByKey,
            Map<StationWorkKey, Integer> demandPriorityByKey) {}

    /**
     * 외부 HTTP 호출(API-PRD-07, API-RNT-39, API-RPT-13)과 OR-Tools 계산은 트랜잭션 밖에서 실행하고,
     * 회차 선점·복구 저장·판단 스냅샷·노선 확정은 각각 짧은 트랜잭션으로 분리한다.
     */
    public JudgmentResult execute(JudgmentRequest request) {
        String centerId = request.centerId();
        JudgmentTrigger trigger = request.trigger();
        OffsetDateTime effectiveRoundAt = resolveRoundAt(trigger, request.roundAt());
        SolveMode solveMode = resolveSolveMode(trigger, effectiveRoundAt);

        // 1. 지자체 운영 상태 확인, 회차 선점(E6), 출발 시간 설정 확인(E8), 예측 복구 필요 여부 판단
        ClaimOutcome claim =
                Objects.requireNonNull(tx.execute(status -> claimAndCheck(centerId, trigger, effectiveRoundAt)));
        if (claim.stopOutcome() != null) {
            String roundResult = claim.stopOutcome() == JudgmentOutcome.DEPARTURE_TIME_MISSING ? "HOLD" : null;
            String reason =
                    claim.stopOutcome() == JudgmentOutcome.DEPARTURE_TIME_MISSING ? "DEPARTURE_TIME_MISSING" : null;
            return new JudgmentResult(claim.stopOutcome(), effectiveRoundAt, roundResult, reason, null, 0, 0);
        }
        Coordinate centerLocation = Objects.requireNonNull(claim.centerLocation());

        try {
            return runAfterClaim(request, centerId, trigger, effectiveRoundAt, solveMode, centerLocation, claim);
        } catch (RuntimeException ex) {
            if (effectiveRoundAt != null) {
                try {
                    tx.executeWithoutResult(
                            status -> finalizeRoundFailure(centerId, effectiveRoundAt, "INTERNAL_ERROR"));
                } catch (RuntimeException suppressed) {
                    ex.addSuppressed(suppressed);
                }
            }
            throw ex;
        }
    }

    private JudgmentResult runAfterClaim(
            JudgmentRequest request,
            String centerId,
            JudgmentTrigger trigger,
            @Nullable OffsetDateTime effectiveRoundAt,
            SolveMode solveMode,
            Coordinate centerLocation,
            ClaimOutcome claim) {
        // 2-1. E5: 재고 기준 미수신·만료 시 API-PRD-07 1회 복구 조회(트랜잭션 밖, 재시도 없음)
        if (claim.needsPredictionRecovery()) {
            Optional<CenterPlanState> recovered = predictionPlanSource.readPlanState(centerId);
            recovered.ifPresent(state -> tx.executeWithoutResult(status -> saveRecoveredPlan(state)));
        }

        // 2-2. 필요 시 현장 현황(API-RNT-39·API-RPT-13) 갱신(트랜잭션 밖, 실패 시 E3로 기존 계획 유지)
        // 같은 10분 회차에 다른 센터 이벤트가 이미 현장 현황을 받았으면 중복 호출하지 않고 사본을 재사용한다.
        if (request.refreshFieldStatus() && !hasFreshFieldStatusForRound(effectiveRoundAt)) {
            RefreshResult refreshed = refreshFieldStatus.execute();
            if (!refreshed.succeeded()) {
                String failReason = refreshed.failReason() != null ? refreshed.failReason() : "FIELD_STATUS_FAILED";
                if (effectiveRoundAt != null) {
                    tx.executeWithoutResult(status -> finalizeRoundFailure(centerId, effectiveRoundAt, failReason));
                }
                return new JudgmentResult(
                        JudgmentOutcome.FIELD_STATUS_FAILED, effectiveRoundAt, "FAILED", failReason, null, 0, 0);
            }
        }

        // 3. 센터 스냅샷 조회, R-FOP-04 판단표 평가, station_status 판단 결과 기록, 후보 노드 구성
        PlanningSnapshot snapshot = Objects.requireNonNull(tx.execute(status -> buildPlanningSnapshot(
                centerId, centerLocation, trigger, effectiveRoundAt, solveMode, request.targetRecalcSeq())));

        // 4. OR-Tools 노선 계산과 전·후처리(트랜잭션 밖)
        RoutingParameters routingParams = new RoutingParameters(
                solverProperties.roadDetourFactor(),
                solverProperties.truckSpeedKmh(),
                solverProperties.serviceSecondsPerBike(),
                solverProperties.maxHorizonSeconds());

        DriverPreFilterResult preFilter = RoutePlanGuard.filterFeasibleDrivers(
                snapshot.drivers(), snapshot.tasks(), centerLocation, routingParams);
        Map<String, List<String>> adjustedBikesByNodeId = new HashMap<>(snapshot.bikeNosByNodeId());
        List<TaskNode> solverTasks =
                filterAndDeductExcludedDriverTasks(snapshot, preFilter.excludedDrivers(), adjustedBikesByNodeId);

        RouteSolveResult solveResult = routeSolver.solve(new RouteSolveRequest(
                centerId, centerLocation, snapshot.now(), solveMode, preFilter.feasibleDrivers(), solverTasks));

        if (solveResult.status() == SolveStatus.TIMEOUT || solveResult.status() == SolveStatus.NO_SOLUTION) {
            log.warn("노선 계산 실패로 기존 계획 유지 centerId={} status={}", centerId, solveResult.status());
            if (effectiveRoundAt != null) {
                tx.executeWithoutResult(status -> finalizeRoundFailure(centerId, effectiveRoundAt, "SOLVER_FAILED"));
            }
            return new JudgmentResult(
                    JudgmentOutcome.SOLVER_FAILED, effectiveRoundAt, "FAILED", "SOLVER_FAILED", null, 0, 0);
        }

        PostValidationResult post = RoutePlanGuard.validateAndMergeRoutes(
                preFilter.feasibleDrivers(),
                solveResult.routes(),
                snapshot.tailNodesByDriver(),
                snapshot.workingStationByDriver(),
                snapshot.workingNodeIdsByDriver(),
                adjustedBikesByNodeId,
                centerLocation,
                snapshot.now(),
                routingParams);

        Set<String> allWorkingNodeIds = new HashSet<>();
        for (Set<String> ids : snapshot.workingNodeIdsByDriver().values()) {
            allWorkingNodeIds.addAll(ids);
        }
        List<RouteSolver.UnassignedTask> filteredUnassigned = solveResult.unassigned().stream()
                .filter(u -> !allWorkingNodeIds.contains(u.nodeId()))
                .toList();

        List<DroppedTask> allDropped = new ArrayList<>();
        allDropped.addAll(RoutePlanGuard.mapSolverUnassigned(filteredUnassigned, snapshot.priorityByNodeId()));
        allDropped.addAll(post.droppedTasks());

        List<ValidatedDriverRoute> routesToCommit = post.routes();
        List<DroppedTask> droppedToCommit = allDropped;

        // PARTIAL 계산에서 기존에 배정돼 있고 아직 필요한 유효 작업이 미배정으로 밀려나면
        // 제외 기사의 보존량을 먼저 반영한 뒤 정상 기사의 기존 유효 노선(RoutePlanGuard 검증·ETA 재계산·취소·축소 반영)을 유지한다(F-FOP-09 0.5).
        // 단, 더 높은 우선순위 작업(긴급 1 > 고장 회수 2 > 일반 3)이 새로 배정되면서 하위 우선순위 작업이 밀린 경우는 정상 선점으로 허용한다.
        if (solveMode == SolveMode.PARTIAL
                && !snapshot.existingRouteCandidates().isEmpty()) {
            Map<String, List<String>> preservedBikesByNodeId = new HashMap<>(snapshot.bikeNosByNodeId());
            List<DriverRoute> preservedDriverRoutes = buildPreservedDriverRoutesAfterFilter(
                    snapshot, preFilter.feasibleDrivers(), preFilter.excludedDrivers(), preservedBikesByNodeId);
            PostValidationResult validatedPreserved = RoutePlanGuard.validateAndMergeRoutes(
                    preFilter.feasibleDrivers(),
                    preservedDriverRoutes,
                    Map.of(),
                    snapshot.workingStationByDriver(),
                    snapshot.workingNodeIdsByDriver(),
                    preservedBikesByNodeId,
                    centerLocation,
                    snapshot.now(),
                    routingParams);
            Map<StationWorkKey, Integer> preservedAssigned =
                    computeNewAssignedQuantities(validatedPreserved.routes(), snapshot, preFilter.excludedDrivers());
            Map<StationWorkKey, Integer> newAssigned =
                    computeNewAssignedQuantities(post.routes(), snapshot, preFilter.excludedDrivers());
            if (isPartialRegressed(preservedAssigned, newAssigned, snapshot.demandPriorityByKey())) {
                routesToCommit = validatedPreserved.routes();
                droppedToCommit = buildIncrementalDroppedTasks(snapshot, preservedAssigned);
            }
        }

        // 5. 노선 확정 저장 및 배정 변경 알림 기록
        CommitResult commit = commitCenterRoutePlan.execute(new CommitCommand(
                centerId,
                snapshot.planVersion(),
                snapshot.handledRecalcSeq(),
                snapshot.sessionIdByDriver(),
                snapshot.expectedPendingByStationWorkType(),
                snapshot.appliedRuleByStation(),
                snapshot.reportByBikeNo(),
                routesToCommit,
                droppedToCommit));

        if (commit.status() == CommitStatus.VERSION_CONFLICT) {
            if (effectiveRoundAt != null) {
                tx.executeWithoutResult(status -> finalizeRoundFailure(centerId, effectiveRoundAt, "VERSION_CONFLICT"));
            }
            return new JudgmentResult(
                    JudgmentOutcome.VERSION_CONFLICT,
                    effectiveRoundAt,
                    "FAILED",
                    "VERSION_CONFLICT",
                    commit.planVersion(),
                    0,
                    0);
        }
        if (commit.status() == CommitStatus.TENANT_NOT_OPERATING) {
            if (effectiveRoundAt != null) {
                tx.executeWithoutResult(
                        status -> finalizeRoundFailure(centerId, effectiveRoundAt, "TENANT_NOT_OPERATING"));
            }
            return new JudgmentResult(
                    JudgmentOutcome.TENANT_NOT_OPERATING,
                    effectiveRoundAt,
                    "FAILED",
                    "TENANT_NOT_OPERATING",
                    commit.planVersion(),
                    0,
                    0);
        }

        // 6. judgment_round 최종 결과 저장
        String roundResult = determineRoundResult(snapshot);
        String roundReason = determineRoundReason(roundResult, snapshot);
        if (effectiveRoundAt != null) {
            tx.executeWithoutResult(status ->
                    finalizeRoundSuccess(centerId, effectiveRoundAt, snapshot, commit, roundResult, roundReason));
        }

        return new JudgmentResult(
                JudgmentOutcome.COMPLETED,
                effectiveRoundAt,
                roundResult,
                roundReason,
                commit.planVersion(),
                commit.assignedVisitCount(),
                commit.unassignedQty());
    }

    public static OffsetDateTime truncateTo10Min(OffsetDateTime timestamp) {
        OffsetDateTime kst = timestamp.withOffsetSameInstant(KST);
        int truncatedMinute = (kst.getMinute() / 10) * 10;
        return kst.withMinute(truncatedMinute).withSecond(0).withNano(0);
    }

    private @Nullable OffsetDateTime resolveRoundAt(JudgmentTrigger trigger, @Nullable OffsetDateTime requested) {
        if (trigger == JudgmentTrigger.RECALC) {
            return null;
        }
        OffsetDateTime base = requested != null ? requested : dbTime.now().atOffset(KST);
        return truncateTo10Min(base);
    }

    private static SolveMode resolveSolveMode(JudgmentTrigger trigger, @Nullable OffsetDateTime roundAt) {
        if (trigger == JudgmentTrigger.PLAN_EVENT) {
            return SolveMode.FULL;
        }
        if (trigger == JudgmentTrigger.DEADLINE
                && roundAt != null
                && roundAt.getHour() % 2 == 0
                && roundAt.getMinute() == 0) {
            return SolveMode.FULL;
        }
        return SolveMode.PARTIAL;
    }

    private ClaimOutcome claimAndCheck(
            String centerId, JudgmentTrigger trigger, @Nullable OffsetDateTime effectiveRoundAt) {
        String tenantStatus = jdbc.sql("select current_status from tenant_snapshot where singleton_id = 1")
                .query(String.class)
                .optional()
                .orElse(null);
        if (tenantStatus != null && !"ACTIVE".equals(tenantStatus)) {
            return new ClaimOutcome(JudgmentOutcome.TENANT_NOT_OPERATING, null, false);
        }

        CenterRow center = jdbc.sql("""
                select center_id, latitude, longitude, use_status
                  from center_copy
                 where center_id = :centerId
                """)
                .param("centerId", centerId)
                .query((rs, i) -> new CenterRow(
                        rs.getString("center_id"),
                        rs.getDouble("latitude"),
                        rs.getDouble("longitude"),
                        rs.getString("use_status")))
                .optional()
                .orElse(null);
        if (center == null || !"ENABLED".equals(center.useStatus())) {
            return new ClaimOutcome(JudgmentOutcome.CENTER_NOT_FOUND, null, false);
        }

        OffsetDateTime now = dbTime.now().atOffset(KST);
        if (effectiveRoundAt != null) {
            int inserted = jdbc.sql("""
                    insert into judgment_round(center_id, round_at, trigger_type, started_at)
                    values (:centerId, :roundAt, :triggerType, :startedAt)
                    on conflict (center_id, round_at) do nothing
                    """)
                    .param("centerId", centerId)
                    .param("roundAt", effectiveRoundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("triggerType", trigger.name())
                    .param("startedAt", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
            if (inserted == 0) {
                return new ClaimOutcome(JudgmentOutcome.ALREADY_CLAIMED, null, false);
            }
        }

        boolean hasDepartureTime = jdbc.sql("select exists (select 1 from relocation_departure_time)")
                .query(Boolean.class)
                .single();
        if (!hasDepartureTime) {
            if (effectiveRoundAt != null) {
                jdbc.sql("""
                        update judgment_round
                           set result = 'HOLD',
                               reason = 'DEPARTURE_TIME_MISSING',
                               finished_at = :now
                         where center_id = :centerId
                           and round_at = :roundAt
                        """)
                        .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("centerId", centerId)
                        .param("roundAt", effectiveRoundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .update();
            }
            return new ClaimOutcome(JudgmentOutcome.DEPARTURE_TIME_MISSING, null, false);
        }

        boolean needsPredictionRecovery = trigger != JudgmentTrigger.RECALC && needsPredictionRecovery(centerId, now);
        return new ClaimOutcome(null, new Coordinate(center.latitude(), center.longitude()), needsPredictionRecovery);
    }

    private boolean needsPredictionRecovery(String centerId, OffsetDateTime now) {
        String currentPlanId = jdbc.sql("select current_ai_plan_id from center_state where center_id = :centerId")
                .param("centerId", centerId)
                .query(String.class)
                .optional()
                .orElse(null);
        if (currentPlanId == null) {
            return true;
        }
        AiPlanRow plan = loadAiPlan(centerId, currentPlanId);
        if (plan == null) {
            return true;
        }
        return now.isBefore(plan.windowStart()) || !now.isBefore(plan.windowEnd());
    }

    private void saveRecoveredPlan(CenterPlanState state) {
        String centerId = state.centerId();
        jdbc.sql("insert into center_state(center_id) values (:centerId) on conflict do nothing")
                .param("centerId", centerId)
                .update();

        long lastPolicySeq = jdbc.sql("select last_policy_seq from center_state where center_id = :centerId for update")
                .param("centerId", centerId)
                .query(Long.class)
                .single();
        OffsetDateTime now = dbTime.now().atOffset(KST);
        if (!now.isBefore(state.validUntil()) || lastPolicySeq >= state.lastPolicySeq()) {
            return;
        }

        Map<String, Integer> rackCountByStation = new HashMap<>();
        jdbc.sql("select station_id, rack_count from station_copy where center_id = :centerId")
                .param("centerId", centerId)
                .query(rs -> {
                    rackCountByStation.put(rs.getString("station_id"), rs.getInt("rack_count"));
                });

        // D-FOP-31: 조회 복구(QUERY)는 initial_target_until=NULL, recommended_qty=NULL로 저장한다.
        jdbc.sql("""
                insert into ai_plan (
                    center_id, ai_plan_id, policy_seq, policy_id, policy_version,
                    window_start, window_end, initial_target_until, source, received_at
                ) values (
                    :centerId, :planId, :policySeq, :policyId, null,
                    :windowStart, :windowEnd, null, 'QUERY', :receivedAt
                )
                on conflict (center_id, ai_plan_id) do update set
                    policy_seq = excluded.policy_seq,
                    policy_id = excluded.policy_id,
                    policy_version = excluded.policy_version,
                    window_start = excluded.window_start,
                    window_end = excluded.window_end,
                    initial_target_until = excluded.initial_target_until,
                    source = excluded.source,
                    received_at = excluded.received_at,
                    updated_at = now()
                """)
                .param("centerId", centerId)
                .param("planId", state.planId())
                .param("policySeq", state.lastPolicySeq())
                .param("policyId", state.planId())
                .param("windowStart", state.validFrom(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("windowEnd", state.validUntil(), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("receivedAt", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        int updated = jdbc.sql("""
                update center_state
                   set current_ai_plan_id = :planId,
                       last_policy_seq = :policySeq,
                       updated_at = now()
                 where center_id = :centerId
                   and last_policy_seq < :policySeq
                """)
                .param("planId", state.planId())
                .param("policySeq", state.lastPolicySeq())
                .param("centerId", centerId)
                .update();
        if (updated != 1) {
            return;
        }

        jdbc.sql("delete from station_stock_basis where center_id = :centerId and ai_plan_id = :planId")
                .param("centerId", centerId)
                .param("planId", state.planId())
                .update();

        OffsetDateTime targetValidFrom = state.targetValidFrom();
        OffsetDateTime targetValidUntil = state.targetValidUntil();
        boolean targetWindowActive = targetValidFrom != null
                && targetValidUntil != null
                && targetValidFrom.isBefore(targetValidUntil)
                && now.isBefore(targetValidUntil);

        Map<String, Integer> stationCounts = new HashMap<>();
        for (StationPlanState s : state.stations()) {
            stationCounts.merge(s.stationId(), 1, Integer::sum);
        }
        for (StationPlanState s : state.stations()) {
            if (stationCounts.getOrDefault(s.stationId(), 0) != 1) {
                continue;
            }
            Integer rackCount = rackCountByStation.get(s.stationId());
            if (rackCount == null) {
                continue;
            }
            if (s.minStock() < 0
                    || s.minStock() > s.optimalStock()
                    || s.optimalStock() > s.maxStock()
                    || s.maxStock() > rackCount) {
                continue;
            }
            // API-PRD-07에서 direction == null은 보류/누락일 수 있으므로 is_policy_applied = true로 저장해
            // 다음 10분 EV-PRD-03 수신 시 정상 복귀하도록 한다(실제 FORECAST_ONLY는 EV-PRD-03에 오지 않음).
            jdbc.sql("""
                    insert into station_stock_basis (
                        center_id, ai_plan_id, station_id,
                        min_qty, target_qty, max_qty, is_policy_applied, recommended_qty
                    ) values (
                        :centerId, :planId, :stationId,
                        :minQty, :targetQty, :maxQty, true, null
                    )
                    """)
                    .param("centerId", centerId)
                    .param("planId", state.planId())
                    .param("stationId", s.stationId())
                    .param("minQty", s.minStock())
                    .param("targetQty", s.optimalStock())
                    .param("maxQty", s.maxStock())
                    .update();

            if (targetWindowActive && s.direction() != null && isValidTarget(s)) {
                jdbc.sql("""
                        insert into truck_target (
                            station_id, center_id, ai_plan_id, policy_seq, policy_id,
                            direction, target_stock, valid_from, valid_until, source
                        ) values (
                            :stationId, :centerId, :planId, :policySeq, :policyId,
                            :direction, :targetStock, :validFrom, :validUntil, 'QUERY'
                        )
                        on conflict (station_id) do update set
                            center_id = excluded.center_id,
                            ai_plan_id = excluded.ai_plan_id,
                            policy_seq = excluded.policy_seq,
                            policy_id = excluded.policy_id,
                            direction = excluded.direction,
                            target_stock = excluded.target_stock,
                            valid_from = excluded.valid_from,
                            valid_until = excluded.valid_until,
                            source = excluded.source,
                            updated_at = now()
                        where truck_target.policy_seq < excluded.policy_seq
                        """)
                        .param("stationId", s.stationId())
                        .param("centerId", centerId)
                        .param("planId", state.planId())
                        .param("policySeq", state.lastPolicySeq())
                        .param("policyId", state.planId())
                        .param("direction", s.direction())
                        .param("targetStock", s.truckTargetStock(), Types.INTEGER)
                        .param("validFrom", targetValidFrom, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("validUntil", targetValidUntil, Types.TIMESTAMP_WITH_TIMEZONE)
                        .update();
            }
        }
    }

    private static boolean isValidTarget(StationPlanState s) {
        String dir = s.direction();
        Integer stock = s.truckTargetStock();
        if ("DEPLOY".equals(dir)) {
            return stock != null && stock >= s.minStock() && stock <= s.optimalStock();
        }
        if ("COLLECT".equals(dir)) {
            return stock != null && stock >= s.optimalStock() && stock <= s.maxStock();
        }
        if ("NONE".equals(dir)) {
            return stock == null;
        }
        return false;
    }

    private PlanningSnapshot buildPlanningSnapshot(
            String centerId,
            Coordinate centerLocation,
            JudgmentTrigger trigger,
            @Nullable OffsetDateTime effectiveRoundAt,
            SolveMode solveMode,
            @Nullable Long targetRecalcSeq) {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        jdbc.sql("insert into center_state(center_id) values (:centerId) on conflict do nothing")
                .param("centerId", centerId)
                .update();

        CenterStateRow centerState = jdbc.sql("""
                select current_ai_plan_id, last_policy_seq, plan_version, recalc_requested_seq
                  from center_state
                 where center_id = :centerId
                """)
                .param("centerId", centerId)
                .query(CenterStateRow.class)
                .single();

        AiPlanRow aiPlan =
                centerState.currentAiPlanId() != null ? loadAiPlan(centerId, centerState.currentAiPlanId()) : null;

        List<StationRow> stations = jdbc.sql("""
                select station_id, latitude, longitude, rack_count
                  from station_copy
                 where center_id = :centerId
                   and status = 'OPERATING'
                   and is_transfer_pending = false
                 order by station_id
                """)
                .param("centerId", centerId)
                .query((rs, i) -> new StationRow(
                        rs.getString("station_id"),
                        rs.getDouble("latitude"),
                        rs.getDouble("longitude"),
                        rs.getInt("rack_count")))
                .list();

        Map<String, StationRow> stationById = new LinkedHashMap<>();
        for (StationRow s : stations) {
            stationById.put(s.stationId(), s);
        }

        Map<String, BasisRow> basisByStation = new HashMap<>();
        if (aiPlan != null) {
            List<BasisRow> basisRows = jdbc.sql("""
                    select station_id, min_qty, target_qty, max_qty, is_policy_applied
                      from station_stock_basis
                     where center_id = :centerId
                       and ai_plan_id = :planId
                    """)
                    .param("centerId", centerId)
                    .param("planId", aiPlan.aiPlanId())
                    .query((rs, i) -> new BasisRow(
                            rs.getString("station_id"),
                            rs.getInt("min_qty"),
                            rs.getInt("target_qty"),
                            rs.getInt("max_qty"),
                            rs.getBoolean("is_policy_applied")))
                    .list();
            for (BasisRow b : basisRows) {
                basisByStation.put(b.stationId(), b);
            }
        }

        Map<String, TargetRow> targetByStation = new HashMap<>();
        List<TargetRow> targetRows =
                jdbc.sql("""
                select station_id, ai_plan_id, policy_seq, direction, target_stock, valid_from, valid_until
                  from truck_target
                 where center_id = :centerId
                """).param("centerId", centerId).query(TargetRow.class).list();
        for (TargetRow t : targetRows) {
            targetByStation.put(t.stationId(), t);
        }

        // 사본 기준 시각(stock_as_of) 이후 확정된 정상 배치·수거 스캔(점검 자전거 제외)을 LEFT JOIN 단일 SQL로 집계해
        // 동일 스냅샷을 보장하고 대여소별 반복 스캔 조회를 피한다.
        Map<String, Integer> availableByStation = new HashMap<>();
        jdbc.sql("""
                select ss.station_id,
                       greatest(
                           0,
                           ss.available_count + coalesce(
                               sum(case when s.scan_type in ('NORMAL_DEPLOY', 'FIRST_DOCK') then 1
                                        when s.scan_type = 'NORMAL_COLLECT' and not s.is_inspection then -1
                                        else 0 end),
                               0)) as effective_available
                  from station_status ss
                  join station_copy sc on sc.station_id = ss.station_id
                  left join scan s
                    on s.station_id = ss.station_id
                   and s.status = 'CONFIRMED'
                   and s.settled_at > ss.stock_as_of
                   and s.scan_type in ('NORMAL_DEPLOY', 'FIRST_DOCK', 'NORMAL_COLLECT')
                 where sc.center_id = :centerId
                 group by ss.station_id, ss.available_count
                """).param("centerId", centerId).query(rs -> {
            availableByStation.put(rs.getString("station_id"), rs.getInt("effective_available"));
        });

        List<RecoveryRow> recoveryRows = jdbc.sql("""
                select rt.bike_no, rt.station_id, rt.report_id, rt.report_summary
                  from recovery_target rt
                  join station_copy sc on sc.station_id = rt.station_id
                 where rt.location_type = 'STATION'
                   and sc.center_id = :centerId
                   and sc.status = 'OPERATING'
                   and sc.is_transfer_pending = false
                   and not exists (
                       select 1 from scan s
                        where s.bike_no = rt.bike_no
                          and s.scan_type = 'RECOVER'
                          and s.status = 'CONFIRMED'
                          and s.settled_at > rt.snapshot_at
                   )
                   and not exists (
                       select 1 from not_found_report nf
                        where nf.bike_no = rt.bike_no
                          and nf.status = 'REFLECTED'
                          and nf.settled_at > rt.snapshot_at
                   )
                 order by rt.station_id, rt.bike_no
                """)
                .param("centerId", centerId)
                .query(RecoveryRow.class)
                .list();

        Map<String, BikeReportInfo> reportByBikeNo = new HashMap<>();
        Map<String, List<String>> recoveryBikesByStation = new LinkedHashMap<>();
        for (RecoveryRow r : recoveryRows) {
            if (r.reportId() != null || r.reportSummary() != null) {
                reportByBikeNo.put(r.bikeNo(), new BikeReportInfo(r.reportId(), r.reportSummary()));
            }
            recoveryBikesByStation
                    .computeIfAbsent(r.stationId(), k -> new ArrayList<>())
                    .add(r.bikeNo());
        }

        List<ActiveDriverRow> driverRows = jdbc.sql("""
                select d.driver_id,
                       ds.session_id,
                       d.normal_load,
                       d.broken_load,
                       d.last_latitude,
                       d.last_longitude,
                       ds.scheduled_departure_at,
                       exists (
                           select 1 from visit v
                            where v.session_id = ds.session_id
                              and v.status in ('WORKING', 'DONE')
                       ) as has_started_work
                  from driver d
                  join driver_session ds on ds.session_id = d.active_session_id
                 where d.center_id = :centerId
                   and d.lock_status = 'NORMAL'
                   and ds.status = 'ACTIVE'
                 order by d.driver_id
                """)
                .param("centerId", centerId)
                .query((rs, i) -> new ActiveDriverRow(
                        rs.getString("driver_id"),
                        rs.getString("session_id"),
                        rs.getInt("normal_load"),
                        rs.getInt("broken_load"),
                        rs.getObject("last_latitude") != null ? rs.getDouble("last_latitude") : null,
                        rs.getObject("last_longitude") != null ? rs.getDouble("last_longitude") : null,
                        rs.getObject("scheduled_departure_at", OffsetDateTime.class),
                        rs.getBoolean("has_started_work")))
                .list();

        Map<String, Set<String>> cooldownsByDriver = new HashMap<>();
        if (!driverRows.isEmpty()) {
            List<String> driverIds =
                    driverRows.stream().map(ActiveDriverRow::driverId).toList();
            jdbc.sql("""
                    select driver_id, station_id
                      from skip_cooldown
                     where driver_id in (:driverIds)
                       and expires_at > :now
                    """)
                    .param("driverIds", driverIds)
                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .query(rs -> {
                        cooldownsByDriver
                                .computeIfAbsent(rs.getString("driver_id"), k -> new HashSet<>())
                                .add(rs.getString("station_id"));
                    });
        }

        List<OpenVisitRow> openVisits = jdbc.sql("""
                select visit_id, driver_id, place_type, station_id, visit_seq, status, origin
                  from visit
                 where center_id = :centerId
                   and status in ('PLANNED', 'WORKING')
                 order by driver_id, visit_seq
                """)
                .param("centerId", centerId)
                .query(OpenVisitRow.class)
                .list();

        List<OpenTaskRow> openTasks = jdbc.sql("""
                select task_id, station_id, work_type, visit_id, assigned_qty, done_qty, priority, origin
                  from visit_task
                 where center_id = :centerId
                   and status = 'OPEN'
                 order by task_id
                """)
                .param("centerId", centerId)
                .query(OpenTaskRow.class)
                .list();

        Map<String, List<String>> pendingBikesByTaskId = new HashMap<>();
        List<PendingTaskBikeRow> pendingBikeRows = jdbc.sql("""
                select tb.task_id, tb.bike_no
                  from task_bike tb
                  join visit_task vt on vt.task_id = tb.task_id
                 where vt.center_id = :centerId
                   and vt.status = 'OPEN'
                   and tb.status = 'PENDING'
                 order by tb.task_id, tb.bike_no
                """)
                .param("centerId", centerId)
                .query(PendingTaskBikeRow.class)
                .list();
        for (PendingTaskBikeRow row : pendingBikeRows) {
            pendingBikesByTaskId
                    .computeIfAbsent(row.taskId(), k -> new ArrayList<>())
                    .add(row.bikeNo());
        }

        // 미완료 배정량 P 집계 및 방문/작업 인덱싱
        Map<StationWorkKey, Integer> expectedPending = new HashMap<>();
        Map<String, List<OpenTaskRow>> tasksByVisit = new HashMap<>();
        Set<StationWorkKey> existingAutoKeys = new HashSet<>();
        for (OpenTaskRow t : openTasks) {
            if (t.visitId() != null) {
                tasksByVisit
                        .computeIfAbsent(t.visitId(), k -> new ArrayList<>())
                        .add(t);
                if (t.stationId() != null) {
                    TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                    int rem = Math.max(0, t.assignedQty() - t.doneQty());
                    expectedPending.merge(new StationWorkKey(t.stationId(), wt), rem, Integer::sum);
                    if ("AUTO".equals(t.origin())) {
                        existingAutoKeys.add(new StationWorkKey(t.stationId(), wt));
                    }
                }
            }
        }

        // 대여소별 R-FOP-04 판단표 평가
        Map<String, StockJudgmentResult> judgmentByStation = new LinkedHashMap<>();
        Map<String, String> appliedRuleByStation = new HashMap<>();
        int aiCount = 0;
        int legacyCount = 0;
        int holdCount = 0;
        Map<RuleReason, Integer> legacyReasons = new HashMap<>();
        Map<RuleReason, Integer> holdReasons = new HashMap<>();

        for (StationRow station : stations) {
            Integer available = availableByStation.get(station.stationId());
            if (available == null) {
                continue;
            }
            BasisRow basisRow = basisByStation.get(station.stationId());
            StockBasis basis = basisRow != null && aiPlan != null
                    ? new StockBasis(
                            aiPlan.aiPlanId(),
                            basisRow.minQty(),
                            basisRow.targetQty(),
                            basisRow.maxQty(),
                            basisRow.policyApplied(),
                            aiPlan.windowStart(),
                            aiPlan.windowEnd())
                    : null;
            TargetRow targetRow = targetByStation.get(station.stationId());
            TruckTargetSnapshot target = targetRow != null
                    ? new TruckTargetSnapshot(
                            targetRow.aiPlanId(),
                            targetRow.policySeq(),
                            targetRow.direction(),
                            targetRow.targetStock(),
                            targetRow.validFrom(),
                            targetRow.validUntil())
                    : null;

            int pendingDeploy = expectedPending.getOrDefault(
                    new StationWorkKey(station.stationId(), TaskWorkType.NORMAL_DEPLOY), 0);
            int pendingCollect = expectedPending.getOrDefault(
                    new StationWorkKey(station.stationId(), TaskWorkType.NORMAL_COLLECT), 0);

            StockJudgmentResult judgment = StockJudgmentPolicy.judge(new StockJudgmentInput(
                    available,
                    station.rackCount(),
                    centerState.lastPolicySeq(),
                    basis,
                    target,
                    pendingDeploy,
                    pendingCollect,
                    now));
            judgmentByStation.put(station.stationId(), judgment);

            if (judgment.appliedRule() == AppliedRule.AI_TARGET) {
                aiCount++;
                appliedRuleByStation.put(station.stationId(), "AI_TARGET");
            } else if (judgment.appliedRule() == AppliedRule.LEGACY_RULE) {
                legacyCount++;
                appliedRuleByStation.put(station.stationId(), "LEGACY_RULE");
                if (judgment.ruleReason() != null) {
                    legacyReasons.merge(judgment.ruleReason(), 1, Integer::sum);
                }
            } else {
                holdCount++;
                if (judgment.ruleReason() != null) {
                    holdReasons.merge(judgment.ruleReason(), 1, Integer::sum);
                }
            }

            if (effectiveRoundAt != null) {
                jdbc.sql("""
                        update station_status
                           set applied_rule = :appliedRule,
                               rule_reason = :ruleReason,
                               judged_round_at = :roundAt,
                               updated_at = now()
                         where station_id = :stationId
                        """)
                        .param("appliedRule", judgment.appliedRule().name())
                        .param(
                                "ruleReason",
                                judgment.ruleReason() != null
                                        ? judgment.ruleReason().name()
                                        : null,
                                Types.VARCHAR)
                        .param("roundAt", effectiveRoundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                        .param("stationId", station.stationId())
                        .update();
            }
        }

        // 기사별 WORKING·MANUAL·PARTIAL 꼬리(tail) 고정분 추출 및 TaskNode 구성
        Map<String, List<OpenVisitRow>> visitsByDriver = new HashMap<>();
        for (OpenVisitRow v : openVisits) {
            visitsByDriver.computeIfAbsent(v.driverId(), k -> new ArrayList<>()).add(v);
        }

        List<TaskNode> taskNodes = new ArrayList<>();
        Map<String, List<String>> bikeNosByNodeId = new HashMap<>();
        Map<String, Integer> priorityByNodeId = new HashMap<>();
        Map<String, List<TaskNode>> tailNodesByDriver = new HashMap<>();
        Map<String, String> workingStationByDriver = new HashMap<>();
        Map<String, Set<String>> workingNodeIdsByDriver = new HashMap<>();
        Set<String> manualWorkingLockedNodeIds = new HashSet<>();
        Map<StationWorkKey, Integer> coveredNormalQty = new HashMap<>();
        Map<StationWorkKey, Integer> coveredAutoNormalQty = new HashMap<>();
        Map<StationWorkKey, Integer> manualNormalQty = new HashMap<>();
        Set<String> coveredBrokenBikes = new HashSet<>();
        Set<String> coveredTaskIds = new HashSet<>();
        Map<String, List<ExcludedDriverTaskSpec>> uncoveredHeadTasksByDriver = new HashMap<>();

        // MANUAL 방문 또는 AUTO 방문 안의 MANUAL 작업은 자동 노선에서 덮지 않으므로 이미 확보된 수량/자전거로 집계
        Map<StationWorkKey, Integer> nonRoutePreservedAssignedByKey = new HashMap<>();
        for (OpenVisitRow v : openVisits) {
            boolean visitIsManual = "MANUAL".equals(v.origin());
            for (OpenTaskRow t : tasksByVisit.getOrDefault(v.visitId(), List.of())) {
                if (!visitIsManual && !"MANUAL".equals(t.origin())) {
                    continue;
                }
                int rem = Math.max(0, t.assignedQty() - t.doneQty());
                if (rem <= 0 || t.stationId() == null) {
                    continue;
                }
                if (!coveredTaskIds.add(t.taskId())) {
                    continue;
                }
                TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                    StationWorkKey swKey = new StationWorkKey(t.stationId(), wt);
                    coveredNormalQty.merge(swKey, rem, Integer::sum);
                    nonRoutePreservedAssignedByKey.merge(swKey, rem, Integer::sum);
                    if ("AUTO".equals(t.origin())) {
                        coveredAutoNormalQty.merge(swKey, rem, Integer::sum);
                    } else {
                        manualNormalQty.merge(swKey, rem, Integer::sum);
                    }
                } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                    List<String> bikes = pendingBikesByTaskId.getOrDefault(t.taskId(), List.of());
                    coveredBrokenBikes.addAll(bikes);
                    nonRoutePreservedAssignedByKey.merge(new StationWorkKey(t.stationId(), wt), rem, Integer::sum);
                }
            }
        }

        // 모든 기사의 WORKING 보존량을 기사 순회 전에 먼저 집계해, 앞 기사의 PARTIAL tail 계산 시 뒤 기사의 WORKING 잔량도 반영되도록 한다.
        for (OpenVisitRow v : openVisits) {
            if (!"WORKING".equals(v.status()) || !"STATION".equals(v.placeType()) || v.stationId() == null) {
                continue;
            }
            for (OpenTaskRow t : tasksByVisit.getOrDefault(v.visitId(), List.of())) {
                int rem = Math.max(0, t.assignedQty() - t.doneQty());
                if (rem <= 0) {
                    continue;
                }
                if (!coveredTaskIds.add(t.taskId())) {
                    continue;
                }
                TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                    StationWorkKey swKey = new StationWorkKey(v.stationId(), wt);
                    coveredNormalQty.merge(swKey, rem, Integer::sum);
                    if ("AUTO".equals(t.origin())) {
                        coveredAutoNormalQty.merge(swKey, rem, Integer::sum);
                    }
                } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                    coveredBrokenBikes.addAll(pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()));
                }
            }
        }

        Map<String, String> sessionIdByDriver = new LinkedHashMap<>();
        List<DriverState> drivers = new ArrayList<>(driverRows.size());
        int partialHeadSize = solverProperties.partialHeadSize();

        for (ActiveDriverRow dr : driverRows) {
            sessionIdByDriver.put(dr.driverId(), dr.sessionId());
            Coordinate startLoc = dr.lastLatitude() != null && dr.lastLongitude() != null
                    ? new Coordinate(dr.lastLatitude(), dr.lastLongitude())
                    : centerLocation;

            List<OpenVisitRow> dVisits = visitsByDriver.getOrDefault(dr.driverId(), List.of());
            String lockedNodeId = null;
            int workingLockedNodeCount = 0;

            // 1) WORKING 방문 처리: 첫 작업만 잠금 노드(lockedNodeId)로 계산기에 전달하고, 나머지 WORKING 작업은 DB 보존분으로만 집계
            for (OpenVisitRow v : dVisits) {
                if (!"WORKING".equals(v.status()) || !"STATION".equals(v.placeType()) || v.stationId() == null) {
                    continue;
                }
                StationRow st = stationById.get(v.stationId());
                if (st == null) {
                    continue;
                }
                workingStationByDriver.put(dr.driverId(), v.stationId());
                Set<String> ownNodeIds = workingNodeIdsByDriver.computeIfAbsent(dr.driverId(), k -> new HashSet<>());
                Coordinate loc = new Coordinate(st.latitude(), st.longitude());
                for (OpenTaskRow t : tasksByVisit.getOrDefault(v.visitId(), List.of())) {
                    int rem = Math.max(0, t.assignedQty() - t.doneQty());
                    if (rem <= 0) {
                        continue;
                    }
                    TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                    if (wt == TaskWorkType.CENTER_UNLOAD) {
                        continue;
                    }
                    if (lockedNodeId == null) {
                        String nodeId = "W:" + t.taskId();
                        TaskNode node = TaskNode.of(nodeId, v.stationId(), loc, wt, rem, t.priority(), true);
                        taskNodes.add(node);
                        priorityByNodeId.put(nodeId, t.priority());
                        ownNodeIds.add(nodeId);
                        lockedNodeId = nodeId;
                        workingLockedNodeCount = 1;
                        if ("MANUAL".equals(v.origin()) || "MANUAL".equals(t.origin())) {
                            manualWorkingLockedNodeIds.add(nodeId);
                        }
                        if (wt == TaskWorkType.BROKEN_RECOVER) {
                            List<String> bikes = pendingBikesByTaskId.getOrDefault(t.taskId(), List.of());
                            bikeNosByNodeId.put(nodeId, bikes);
                        }
                    } else if (!"MANUAL".equals(v.origin()) && !"MANUAL".equals(t.origin())) {
                        nonRoutePreservedAssignedByKey.merge(new StationWorkKey(v.stationId(), wt), rem, Integer::sum);
                    }
                    if (coveredTaskIds.add(t.taskId())) {
                        if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                            StationWorkKey swKey = new StationWorkKey(v.stationId(), wt);
                            coveredNormalQty.merge(swKey, rem, Integer::sum);
                            if ("AUTO".equals(t.origin())) {
                                coveredAutoNormalQty.merge(swKey, rem, Integer::sum);
                            }
                        } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                            coveredBrokenBikes.addAll(pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()));
                        }
                    }
                }
            }

            // 2) PLANNED AUTO 방문 처리: 도착 임박 보호(500m) 및 PARTIAL 노드 수 기준 꼬리(tail) 분리
            List<OpenVisitRow> plannedAutoStations = dVisits.stream()
                    .filter(v -> "PLANNED".equals(v.status())
                            && "AUTO".equals(v.origin())
                            && "STATION".equals(v.placeType())
                            && v.stationId() != null)
                    .sorted(Comparator.comparingInt(OpenVisitRow::visitSeq))
                    .toList();

            if (lockedNodeId == null && !plannedAutoStations.isEmpty()) {
                OpenVisitRow firstPlanned = plannedAutoStations.getFirst();
                StationRow firstStation =
                        firstPlanned.stationId() != null ? stationById.get(firstPlanned.stationId()) : null;
                if (firstStation != null
                        && straightMeters(startLoc, new Coordinate(firstStation.latitude(), firstStation.longitude()))
                                <= ARRIVAL_PROTECTION_METERS) {
                    StockJudgmentResult firstJudgment = judgmentByStation.get(firstStation.stationId());
                    for (OpenTaskRow t : tasksByVisit.getOrDefault(firstPlanned.visitId(), List.of())) {
                        if (coveredTaskIds.contains(t.taskId())) {
                            continue;
                        }
                        int rem = Math.max(0, t.assignedQty() - t.doneQty());
                        if (rem <= 0) {
                            continue;
                        }
                        TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                        if (wt == TaskWorkType.CENTER_UNLOAD) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_DEPLOY
                                && firstJudgment != null
                                && firstJudgment.cancelUnstartedDeploy()) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_COLLECT
                                && firstJudgment != null
                                && firstJudgment.cancelUnstartedCollect()) {
                            continue;
                        }
                        int lockedQty = rem;
                        if ((wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT)
                                && firstJudgment != null
                                && firstJudgment.appliedRule() != AppliedRule.HOLD
                                && firstJudgment.requiredQty() > 0) {
                            int allowed = Math.max(
                                    0,
                                    firstJudgment.requiredQty()
                                            - coveredNormalQty.getOrDefault(
                                                    new StationWorkKey(firstStation.stationId(), wt), 0));
                            lockedQty = Math.min(rem, allowed);
                            if (lockedQty <= 0) {
                                continue;
                            }
                        }
                        List<String> validLockedBikes = List.of();
                        if (wt == TaskWorkType.BROKEN_RECOVER) {
                            Set<String> stationRecoverySet = new HashSet<>(
                                    recoveryBikesByStation.getOrDefault(firstStation.stationId(), List.of()));
                            validLockedBikes = pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()).stream()
                                    .filter(stationRecoverySet::contains)
                                    .toList();
                            if (validLockedBikes.isEmpty()) {
                                continue;
                            }
                            lockedQty = validLockedBikes.size();
                        }
                        String nodeId = "L:" + t.taskId();
                        TaskNode node = TaskNode.of(
                                nodeId,
                                firstStation.stationId(),
                                new Coordinate(firstStation.latitude(), firstStation.longitude()),
                                wt,
                                lockedQty,
                                t.priority(),
                                true);
                        taskNodes.add(node);
                        priorityByNodeId.put(nodeId, t.priority());
                        lockedNodeId = nodeId;
                        coveredTaskIds.add(t.taskId());
                        if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                            StationWorkKey swKey = new StationWorkKey(firstStation.stationId(), wt);
                            coveredNormalQty.merge(swKey, lockedQty, Integer::sum);
                            if ("AUTO".equals(t.origin())) {
                                coveredAutoNormalQty.merge(swKey, lockedQty, Integer::sum);
                            }
                        } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                            bikeNosByNodeId.put(nodeId, validLockedBikes);
                            coveredBrokenBikes.addAll(validLockedBikes);
                        }
                        break;
                    }
                }
            }

            // PARTIAL 모드에서는 OrToolsRouteSolver의 기사당 작업 노드 상한(partialHeadSize)에 맞춰
            // WORKING 노드와 5대 분할 노드 수를 모두 계산해 들어가는 방문만 head에 두고 나머지는 tail로 보존한다.
            List<OpenVisitRow> headPlannedVisits = new ArrayList<>();
            if (solveMode == SolveMode.PARTIAL) {
                int remainingHeadNodes = Math.max(0, partialHeadSize - workingLockedNodeCount);
                List<TaskNode> tailNodes = new ArrayList<>();
                boolean spillingToTail = false;

                for (OpenVisitRow plannedVisit : plannedAutoStations) {
                    StationRow st = plannedVisit.stationId() != null ? stationById.get(plannedVisit.stationId()) : null;
                    if (st == null) {
                        continue;
                    }
                    int visitNodeCost = estimateVisitNodeCount(
                            tasksByVisit.getOrDefault(plannedVisit.visitId(), List.of()),
                            judgmentByStation.get(st.stationId()),
                            coveredTaskIds,
                            coveredNormalQty,
                            st.stationId());
                    if (!spillingToTail && visitNodeCost <= remainingHeadNodes) {
                        remainingHeadNodes -= visitNodeCost;
                        headPlannedVisits.add(plannedVisit);
                        continue;
                    }
                    spillingToTail = true;
                    StockJudgmentResult stJudgment = judgmentByStation.get(st.stationId());
                    Coordinate loc = new Coordinate(st.latitude(), st.longitude());
                    for (OpenTaskRow t : tasksByVisit.getOrDefault(plannedVisit.visitId(), List.of())) {
                        if (coveredTaskIds.contains(t.taskId())) {
                            continue;
                        }
                        int rem = Math.max(0, t.assignedQty() - t.doneQty());
                        if (rem <= 0) {
                            continue;
                        }
                        TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                        if (wt == TaskWorkType.CENTER_UNLOAD) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_DEPLOY
                                && stJudgment != null
                                && stJudgment.cancelUnstartedDeploy()) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_COLLECT
                                && stJudgment != null
                                && stJudgment.cancelUnstartedCollect()) {
                            continue;
                        }
                        int tailQty = rem;
                        if ((wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT)
                                && stJudgment != null
                                && stJudgment.appliedRule() != AppliedRule.HOLD) {
                            StationWorkKey swKey = new StationWorkKey(st.stationId(), wt);
                            int allowed =
                                    Math.max(0, stJudgment.requiredQty() - coveredNormalQty.getOrDefault(swKey, 0));
                            tailQty = Math.min(rem, allowed);
                            if (tailQty <= 0) {
                                continue;
                            }
                        }
                        List<String> validTailBikes = List.of();
                        if (wt == TaskWorkType.BROKEN_RECOVER) {
                            Set<String> stationRecoverySet =
                                    new HashSet<>(recoveryBikesByStation.getOrDefault(st.stationId(), List.of()));
                            validTailBikes = pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()).stream()
                                    .filter(stationRecoverySet::contains)
                                    .toList();
                            if (validTailBikes.isEmpty()) {
                                continue;
                            }
                            tailQty = validTailBikes.size();
                        }
                        String nodeId = "T:" + t.taskId();
                        TaskNode node = TaskNode.of(nodeId, st.stationId(), loc, wt, tailQty, t.priority(), true);
                        tailNodes.add(node);
                        priorityByNodeId.put(nodeId, t.priority());
                        coveredTaskIds.add(t.taskId());
                        if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                            StationWorkKey swKey = new StationWorkKey(st.stationId(), wt);
                            coveredNormalQty.merge(swKey, tailQty, Integer::sum);
                            if ("AUTO".equals(t.origin())) {
                                coveredAutoNormalQty.merge(swKey, tailQty, Integer::sum);
                            }
                        } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                            bikeNosByNodeId.put(nodeId, validTailBikes);
                            coveredBrokenBikes.addAll(validTailBikes);
                        }
                    }
                }
                if (!tailNodes.isEmpty()) {
                    tailNodesByDriver.put(dr.driverId(), tailNodes);
                }
            } else {
                headPlannedVisits.addAll(plannedAutoStations);
            }

            // 사전 필터에서 제외될 경우 타 기사에게 중복 배정되지 않도록, 아직 covered되지 않은 head PLANNED AUTO 작업을 기록
            List<ExcludedDriverTaskSpec> uncoveredHead = new ArrayList<>();
            for (OpenVisitRow hv : headPlannedVisits) {
                for (OpenTaskRow t : tasksByVisit.getOrDefault(hv.visitId(), List.of())) {
                    if (coveredTaskIds.contains(t.taskId()) || t.stationId() == null) {
                        continue;
                    }
                    int rem = Math.max(0, t.assignedQty() - t.doneQty());
                    if (rem <= 0) {
                        continue;
                    }
                    TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                    if (wt == TaskWorkType.CENTER_UNLOAD) {
                        continue;
                    }
                    List<String> bikes = wt == TaskWorkType.BROKEN_RECOVER
                            ? List.copyOf(pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()))
                            : List.of();
                    uncoveredHead.add(new ExcludedDriverTaskSpec(t.stationId(), wt, rem, bikes));
                }
            }
            if (!uncoveredHead.isEmpty()) {
                uncoveredHeadTasksByDriver.put(dr.driverId(), List.copyOf(uncoveredHead));
            }

            Set<String> cooldowns = cooldownsByDriver.getOrDefault(dr.driverId(), Set.of());
            drivers.add(new DriverState(
                    dr.driverId(),
                    startLoc,
                    dr.normalLoad(),
                    dr.brokenLoad(),
                    (int) solverProperties.maxHorizonSeconds(),
                    dr.scheduledDepartureAt(),
                    dr.hasStartedWork(),
                    cooldowns,
                    lockedNodeId));
        }

        // 3) 일반 재배치 후보 노드 생성(5대 분할)
        //    E5 보류(HOLD) 또는 현장 현황 미수신 대여소는 기존 미착수 AUTO 일반 작업을 취소하지 않고 그대로 유지한다.
        Map<StationWorkKey, Integer> holdPreservedNormalQty = new HashMap<>();
        Map<StationWorkKey, Integer> holdPreservedPriority = new HashMap<>();
        for (OpenTaskRow t : openTasks) {
            if (!"AUTO".equals(t.origin()) || t.stationId() == null) {
                continue;
            }
            TaskWorkType wt = TaskWorkType.valueOf(t.workType());
            if (wt != TaskWorkType.NORMAL_DEPLOY && wt != TaskWorkType.NORMAL_COLLECT) {
                continue;
            }
            StockJudgmentResult stJudgment = judgmentByStation.get(t.stationId());
            if (stJudgment != null && stJudgment.appliedRule() != AppliedRule.HOLD) {
                continue;
            }
            int rem = Math.max(0, t.assignedQty() - t.doneQty());
            if (rem <= 0) {
                continue;
            }
            StationWorkKey key = new StationWorkKey(t.stationId(), wt);
            holdPreservedNormalQty.merge(key, rem, Integer::sum);
            holdPreservedPriority.merge(key, t.priority(), Math::min);
        }

        for (StationRow station : stations) {
            StockJudgmentResult judgment = judgmentByStation.get(station.stationId());
            Coordinate loc = new Coordinate(station.latitude(), station.longitude());

            if (judgment == null || judgment.appliedRule() == AppliedRule.HOLD) {
                for (TaskWorkType wt : List.of(TaskWorkType.NORMAL_DEPLOY, TaskWorkType.NORMAL_COLLECT)) {
                    StationWorkKey key = new StationWorkKey(station.stationId(), wt);
                    int existingQty = holdPreservedNormalQty.getOrDefault(key, 0);
                    int alreadyCoveredAuto = coveredAutoNormalQty.getOrDefault(key, 0);
                    int remainingNeeded = Math.max(0, existingQty - alreadyCoveredAuto);
                    if (remainingNeeded <= 0) {
                        continue;
                    }
                    int priority = holdPreservedPriority.getOrDefault(key, StockJudgmentPolicy.PRIORITY_NORMAL);
                    List<Integer> chunks = StockJudgmentPolicy.split(remainingNeeded);
                    for (int idx = 0; idx < chunks.size(); idx++) {
                        String nodeId = "H:" + station.stationId() + ":" + wt.name() + ":" + idx;
                        TaskNode node =
                                TaskNode.of(nodeId, station.stationId(), loc, wt, chunks.get(idx), priority, true);
                        taskNodes.add(node);
                        priorityByNodeId.put(nodeId, priority);
                    }
                }
                continue;
            }

            if (judgment.direction() == Direction.NONE || judgment.requiredQty() <= 0) {
                continue;
            }
            TaskWorkType wt =
                    judgment.direction() == Direction.DEPLOY ? TaskWorkType.NORMAL_DEPLOY : TaskWorkType.NORMAL_COLLECT;
            int alreadyCovered = coveredNormalQty.getOrDefault(new StationWorkKey(station.stationId(), wt), 0);
            int remainingNeeded = Math.max(0, judgment.requiredQty() - alreadyCovered);
            if (remainingNeeded <= 0) {
                continue;
            }
            int priority = judgment.priority() != null ? judgment.priority() : StockJudgmentPolicy.PRIORITY_NORMAL;
            boolean isPrevious = existingAutoKeys.contains(new StationWorkKey(station.stationId(), wt));

            List<Integer> chunks = StockJudgmentPolicy.split(remainingNeeded);
            for (int idx = 0; idx < chunks.size(); idx++) {
                String nodeId = "N:" + station.stationId() + ":" + wt.name() + ":" + idx;
                TaskNode node =
                        TaskNode.of(nodeId, station.stationId(), loc, wt, chunks.get(idx), priority, isPrevious);
                taskNodes.add(node);
                priorityByNodeId.put(nodeId, priority);
            }
        }

        // 4) 고장·신고 회수(BROKEN_RECOVER) 후보 노드 생성(보류 시에도 정상 생성, E5)
        for (Map.Entry<String, List<String>> entry : recoveryBikesByStation.entrySet()) {
            String stationId = entry.getKey();
            StationRow station = stationById.get(stationId);
            if (station == null) {
                continue;
            }
            List<String> remainingBikes = entry.getValue().stream()
                    .filter(bike -> !coveredBrokenBikes.contains(bike))
                    .toList();
            if (remainingBikes.isEmpty()) {
                continue;
            }
            boolean isPrevious = existingAutoKeys.contains(new StationWorkKey(stationId, TaskWorkType.BROKEN_RECOVER));
            Coordinate loc = new Coordinate(station.latitude(), station.longitude());

            int chunkIdx = 0;
            for (int start = 0; start < remainingBikes.size(); start += StockJudgmentPolicy.SPLIT_UNIT) {
                int end = Math.min(remainingBikes.size(), start + StockJudgmentPolicy.SPLIT_UNIT);
                List<String> slice = List.copyOf(remainingBikes.subList(start, end));
                String nodeId = "B:" + stationId + ":" + chunkIdx++;
                TaskNode node = TaskNode.of(
                        nodeId, stationId, loc, TaskWorkType.BROKEN_RECOVER, slice.size(), BROKEN_PRIORITY, isPrevious);
                taskNodes.add(node);
                bikeNosByNodeId.put(nodeId, slice);
                priorityByNodeId.put(nodeId, BROKEN_PRIORITY);
            }
        }

        Long handledRecalcSeq = trigger == JudgmentTrigger.RECALC
                ? (targetRecalcSeq != null ? targetRecalcSeq : centerState.recalcRequestedSeq())
                : null;

        // PARTIAL 기존 유효 노선 보존용 스냅샷 및 센터 전체 필요량 집계
        Map<StationWorkKey, Integer> totalDemandByKey = new HashMap<>();
        Map<StationWorkKey, Integer> demandPriorityByKey = new HashMap<>();
        for (StationRow station : stations) {
            StockJudgmentResult judgment = judgmentByStation.get(station.stationId());
            if (judgment == null || judgment.appliedRule() == AppliedRule.HOLD) {
                for (TaskWorkType wt : List.of(TaskWorkType.NORMAL_DEPLOY, TaskWorkType.NORMAL_COLLECT)) {
                    StationWorkKey key = new StationWorkKey(station.stationId(), wt);
                    // HOLD 수요와 preservedAssigned 범위를 일치시키기 위해 AUTO + MANUAL 보존 수량을 합산한다.
                    int qty = holdPreservedNormalQty.getOrDefault(key, 0) + manualNormalQty.getOrDefault(key, 0);
                    if (qty > 0) {
                        totalDemandByKey.put(key, qty);
                        demandPriorityByKey.put(
                                key, holdPreservedPriority.getOrDefault(key, StockJudgmentPolicy.PRIORITY_NORMAL));
                    }
                }
            } else if (judgment.direction() != Direction.NONE && judgment.requiredQty() > 0) {
                TaskWorkType wt = judgment.direction() == Direction.DEPLOY
                        ? TaskWorkType.NORMAL_DEPLOY
                        : TaskWorkType.NORMAL_COLLECT;
                StationWorkKey key = new StationWorkKey(station.stationId(), wt);
                totalDemandByKey.put(key, judgment.requiredQty());
                demandPriorityByKey.put(
                        key, judgment.priority() != null ? judgment.priority() : StockJudgmentPolicy.PRIORITY_NORMAL);
            }
        }
        for (Map.Entry<String, List<String>> entry : recoveryBikesByStation.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                StationWorkKey key = new StationWorkKey(entry.getKey(), TaskWorkType.BROKEN_RECOVER);
                totalDemandByKey.put(key, entry.getValue().size());
                demandPriorityByKey.put(key, BROKEN_PRIORITY);
            }
        }

        List<ExistingDriverRouteCandidate> existingRouteCandidates = List.of();
        if (solveMode == SolveMode.PARTIAL) {
            Map<String, TaskNode> taskNodeById = new HashMap<>(taskNodes.size());
            for (TaskNode tn : taskNodes) {
                taskNodeById.put(tn.nodeId(), tn);
            }
            Map<String, DriverState> driverStateById = new HashMap<>(drivers.size());
            for (DriverState ds : drivers) {
                driverStateById.put(ds.driverId(), ds);
            }
            List<ExistingDriverRouteCandidate> candidates = new ArrayList<>(driverRows.size());
            for (ActiveDriverRow dr : driverRows) {
                DriverState ds = driverStateById.get(dr.driverId());
                String driverLockedId = ds != null ? ds.lockedNodeId() : null;
                TaskNode workingLockedNode = driverLockedId != null && driverLockedId.startsWith("W:")
                        ? taskNodeById.get(driverLockedId)
                        : null;
                Set<String> cooldowns = cooldownsByDriver.getOrDefault(dr.driverId(), Set.of());
                List<OpenVisitRow> dPlannedAuto = visitsByDriver.getOrDefault(dr.driverId(), List.of()).stream()
                        .filter(v -> "PLANNED".equals(v.status()) && "AUTO".equals(v.origin()))
                        .sorted(Comparator.comparingInt(OpenVisitRow::visitSeq))
                        .toList();
                List<ExistingPlannedVisitCandidate> visitCandidates = new ArrayList<>();
                for (OpenVisitRow pv : dPlannedAuto) {
                    if ("CENTER".equals(pv.placeType())) {
                        List<ExistingPlannedTaskCandidate> centerTasks = new ArrayList<>();
                        for (OpenTaskRow t : tasksByVisit.getOrDefault(pv.visitId(), List.of())) {
                            int rem = Math.max(0, t.assignedQty() - t.doneQty());
                            if (rem > 0 && "CENTER_UNLOAD".equals(t.workType())) {
                                centerTasks.add(new ExistingPlannedTaskCandidate(
                                        t.taskId(),
                                        "C:" + t.taskId(),
                                        TaskWorkType.CENTER_UNLOAD,
                                        rem,
                                        t.priority(),
                                        false,
                                        null,
                                        List.of()));
                            }
                        }
                        if (!centerTasks.isEmpty()) {
                            visitCandidates.add(
                                    new ExistingPlannedVisitCandidate(PlaceType.CENTER, null, null, centerTasks));
                        }
                        continue;
                    }
                    if (!"STATION".equals(pv.placeType())
                            || pv.stationId() == null
                            || !stationById.containsKey(pv.stationId())
                            || cooldowns.contains(pv.stationId())) {
                        continue;
                    }
                    StationRow st = stationById.get(pv.stationId());
                    if (st == null) {
                        continue;
                    }
                    Coordinate loc = new Coordinate(st.latitude(), st.longitude());
                    StockJudgmentResult stJudgment = judgmentByStation.get(pv.stationId());
                    Set<String> stationRecoverySet =
                            new HashSet<>(recoveryBikesByStation.getOrDefault(pv.stationId(), List.of()));
                    List<ExistingPlannedTaskCandidate> taskCandidates = new ArrayList<>();
                    for (OpenTaskRow t : tasksByVisit.getOrDefault(pv.visitId(), List.of())) {
                        if (!"AUTO".equals(t.origin())) {
                            continue;
                        }
                        int rem = Math.max(0, t.assignedQty() - t.doneQty());
                        if (rem <= 0) {
                            continue;
                        }
                        TaskWorkType wt = TaskWorkType.valueOf(t.workType());
                        if (wt == TaskWorkType.CENTER_UNLOAD) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_DEPLOY
                                && stJudgment != null
                                && stJudgment.cancelUnstartedDeploy()) {
                            continue;
                        }
                        if (wt == TaskWorkType.NORMAL_COLLECT
                                && stJudgment != null
                                && stJudgment.cancelUnstartedCollect()) {
                            continue;
                        }
                        String lockCandidate = "L:" + t.taskId();
                        String nodeId = lockCandidate.equals(driverLockedId) ? lockCandidate : "P:" + t.taskId();
                        if (wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT) {
                            boolean isHold = stJudgment == null || stJudgment.appliedRule() == AppliedRule.HOLD;
                            Integer reqQty = stJudgment != null && stJudgment.appliedRule() != AppliedRule.HOLD
                                    ? stJudgment.requiredQty()
                                    : null;
                            taskCandidates.add(new ExistingPlannedTaskCandidate(
                                    t.taskId(), nodeId, wt, rem, t.priority(), isHold, reqQty, List.of()));
                        } else if (wt == TaskWorkType.BROKEN_RECOVER) {
                            // 현재 이 대여소(pv.stationId)에 실제로 남아 있는 회수 자전거만 유지한다.
                            List<String> stillAtStation =
                                    pendingBikesByTaskId.getOrDefault(t.taskId(), List.of()).stream()
                                            .filter(stationRecoverySet::contains)
                                            .toList();
                            if (!stillAtStation.isEmpty()) {
                                taskCandidates.add(new ExistingPlannedTaskCandidate(
                                        t.taskId(),
                                        nodeId,
                                        wt,
                                        stillAtStation.size(),
                                        t.priority(),
                                        false,
                                        null,
                                        stillAtStation));
                            }
                        }
                    }
                    if (!taskCandidates.isEmpty()) {
                        visitCandidates.add(new ExistingPlannedVisitCandidate(
                                PlaceType.STATION, pv.stationId(), loc, taskCandidates));
                    }
                }
                candidates.add(new ExistingDriverRouteCandidate(dr.driverId(), workingLockedNode, visitCandidates));
            }
            existingRouteCandidates = List.copyOf(candidates);
        }

        return new PlanningSnapshot(
                now,
                centerState.planVersion(),
                handledRecalcSeq,
                aiPlan != null ? aiPlan.aiPlanId() : null,
                aiPlan != null ? aiPlan.policyId() : null,
                aiPlan != null ? aiPlan.policySeq() : null,
                aiCount,
                legacyCount,
                holdCount,
                dominantReason(legacyReasons),
                dominantReason(holdReasons),
                sessionIdByDriver,
                expectedPending,
                appliedRuleByStation,
                reportByBikeNo,
                drivers,
                taskNodes,
                tailNodesByDriver,
                workingStationByDriver,
                workingNodeIdsByDriver,
                Set.copyOf(manualWorkingLockedNodeIds),
                bikeNosByNodeId,
                priorityByNodeId,
                uncoveredHeadTasksByDriver,
                existingRouteCandidates,
                Map.copyOf(nonRoutePreservedAssignedByKey),
                Map.copyOf(totalDemandByKey),
                Map.copyOf(demandPriorityByKey));
    }

    private @Nullable AiPlanRow loadAiPlan(String centerId, String aiPlanId) {
        return jdbc.sql("""
                select ai_plan_id, policy_id, policy_seq, window_start, window_end
                  from ai_plan
                 where center_id = :centerId
                   and ai_plan_id = :planId
                """)
                .param("centerId", centerId)
                .param("planId", aiPlanId)
                .query(AiPlanRow.class)
                .optional()
                .orElse(null);
    }

    private void finalizeRoundFailure(String centerId, OffsetDateTime roundAt, String reason) {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                update judgment_round
                   set result = 'FAILED',
                       reason = :reason,
                       finished_at = :now
                 where center_id = :centerId
                   and round_at = :roundAt
                """)
                .param("reason", reason)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("centerId", centerId)
                .param("roundAt", roundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void finalizeRoundSuccess(
            String centerId,
            OffsetDateTime roundAt,
            PlanningSnapshot snapshot,
            CommitResult commit,
            String roundResult,
            @Nullable String roundReason) {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                update judgment_round
                   set ai_plan_id = :aiPlanId,
                       policy_id = :policyId,
                       policy_seq = :policySeq,
                       result = :result,
                       reason = :reason,
                       ai_station_count = :aiCount,
                       legacy_station_count = :legacyCount,
                       hold_station_count = :holdCount,
                       unassigned_qty = :unassignedQty,
                       plan_version = :planVersion,
                       finished_at = :now
                 where center_id = :centerId
                   and round_at = :roundAt
                """)
                .param("aiPlanId", snapshot.aiPlanId(), Types.VARCHAR)
                .param("policyId", snapshot.policyId(), Types.VARCHAR)
                .param("policySeq", snapshot.policySeq(), Types.BIGINT)
                .param("result", roundResult)
                .param("reason", roundReason, Types.VARCHAR)
                .param("aiCount", snapshot.aiStationCount())
                .param("legacyCount", snapshot.legacyStationCount())
                .param("holdCount", snapshot.holdStationCount())
                .param("unassignedQty", commit.unassignedQty())
                .param("planVersion", commit.planVersion())
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("centerId", centerId)
                .param("roundAt", roundAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        if (!"AI_TARGET".equals(roundResult)) {
            String detail =
                    "HOLD".equals(roundResult) ? snapshot.dominantHoldReason() : snapshot.dominantLegacyReason();
            log.info(
                    "판단 회차 완료 centerId={} roundAt={} result={} reason={} detail={}",
                    centerId,
                    roundAt,
                    roundResult,
                    roundReason,
                    detail);
        }
    }

    private static List<DriverRoute> buildPreservedDriverRoutesAfterFilter(
            PlanningSnapshot snapshot,
            List<DriverState> feasibleDrivers,
            List<RoutePlanGuard.ExcludedDriver> excludedDrivers,
            Map<String, List<String>> preservedBikesByNodeId) {
        Map<String, TaskNode> taskById = new HashMap<>(snapshot.tasks().size());
        for (TaskNode tn : snapshot.tasks()) {
            taskById.put(tn.nodeId(), tn);
        }
        Set<String> feasibleIds = new HashSet<>(feasibleDrivers.size());
        for (DriverState d : feasibleDrivers) {
            feasibleIds.add(d.driverId());
        }

        // 1) MANUAL·비잠금 WORKING + 제외 기사의 실제 보존 배정량 + 정상 기사의 WORKING AUTO 잠금량을 먼저 고정 반영
        Map<StationWorkKey, Integer> allocated = new HashMap<>(snapshot.nonRoutePreservedAssignedByKey());
        for (RoutePlanGuard.ExcludedDriver ex : excludedDrivers) {
            String driverId = ex.driver().driverId();
            String lockedId = ex.driver().lockedNodeId();
            if (lockedId != null && !snapshot.manualWorkingLockedNodeIds().contains(lockedId)) {
                TaskNode locked = taskById.get(lockedId);
                if (locked != null) {
                    allocated.merge(
                            new StationWorkKey(locked.stationId(), locked.workType()), locked.quantity(), Integer::sum);
                }
            }
            for (ExcludedDriverTaskSpec spec :
                    snapshot.uncoveredHeadTasksByDriver().getOrDefault(driverId, List.of())) {
                allocated.merge(
                        new StationWorkKey(spec.stationId(), spec.workType()), spec.remainingQty(), Integer::sum);
            }
            for (TaskNode tn : snapshot.tailNodesByDriver().getOrDefault(driverId, List.of())) {
                allocated.merge(new StationWorkKey(tn.stationId(), tn.workType()), tn.quantity(), Integer::sum);
            }
        }
        for (ExistingDriverRouteCandidate cand : snapshot.existingRouteCandidates()) {
            if (!feasibleIds.contains(cand.driverId())) {
                continue;
            }
            TaskNode wNode = cand.workingLockedNode();
            if (wNode != null && !snapshot.manualWorkingLockedNodeIds().contains(wNode.nodeId())) {
                allocated.merge(
                        new StationWorkKey(wNode.stationId(), wNode.workType()), wNode.quantity(), Integer::sum);
            }
        }

        // 2) 남은 필요량만 정상 기사의 기존 PLANNED AUTO 노선에 배분
        OffsetDateTime now = snapshot.now();
        List<DriverRoute> routes = new ArrayList<>(feasibleDrivers.size());
        for (ExistingDriverRouteCandidate cand : snapshot.existingRouteCandidates()) {
            if (!feasibleIds.contains(cand.driverId())) {
                continue;
            }
            List<TaskNode> selectedNodes = new ArrayList<>();
            List<PlannedVisit> plannedVisits = new ArrayList<>();
            TaskNode wNode = cand.workingLockedNode();
            if (wNode != null) {
                selectedNodes.add(wNode);
                plannedVisits.add(new PlannedVisit(
                        PlaceType.STATION,
                        wNode.stationId(),
                        now,
                        List.of(new PlannedTask(
                                wNode.nodeId(), wNode.workType(), wNode.quantity(), wNode.priority()))));
            }
            for (ExistingPlannedVisitCandidate vc : cand.plannedVisits()) {
                if (vc.placeType() == PlaceType.CENTER) {
                    List<PlannedTask> centerTasks = vc.tasks().stream()
                            .map(t -> new PlannedTask(null, t.workType(), t.remainingQty(), t.priority()))
                            .toList();
                    if (!centerTasks.isEmpty()) {
                        plannedVisits.add(new PlannedVisit(PlaceType.CENTER, null, now, centerTasks));
                    }
                    continue;
                }
                if (vc.stationId() == null || vc.location() == null) {
                    continue;
                }
                List<PlannedTask> visitTasks = new ArrayList<>();
                for (ExistingPlannedTaskCandidate tc : vc.tasks()) {
                    StationWorkKey key = new StationWorkKey(vc.stationId(), tc.workType());
                    if (tc.workType() == TaskWorkType.NORMAL_DEPLOY || tc.workType() == TaskWorkType.NORMAL_COLLECT) {
                        int keepQty = tc.remainingQty();
                        if (!tc.holdRule() && tc.requiredQty() != null) {
                            int allowed = Math.max(0, tc.requiredQty() - allocated.getOrDefault(key, 0));
                            keepQty = Math.min(tc.remainingQty(), allowed);
                        }
                        if (keepQty <= 0) {
                            continue;
                        }
                        selectedNodes.add(TaskNode.of(
                                tc.nodeId(),
                                vc.stationId(),
                                vc.location(),
                                tc.workType(),
                                keepQty,
                                tc.priority(),
                                true));
                        visitTasks.add(new PlannedTask(tc.nodeId(), tc.workType(), keepQty, tc.priority()));
                        allocated.merge(key, keepQty, Integer::sum);
                    } else if (tc.workType() == TaskWorkType.BROKEN_RECOVER
                            && !tc.validStationBikes().isEmpty()) {
                        int qty = tc.validStationBikes().size();
                        selectedNodes.add(TaskNode.of(
                                tc.nodeId(), vc.stationId(), vc.location(), tc.workType(), qty, tc.priority(), true));
                        preservedBikesByNodeId.put(tc.nodeId(), tc.validStationBikes());
                        visitTasks.add(new PlannedTask(tc.nodeId(), tc.workType(), qty, tc.priority()));
                        allocated.merge(key, qty, Integer::sum);
                    }
                }
                if (!visitTasks.isEmpty()) {
                    plannedVisits.add(new PlannedVisit(PlaceType.STATION, vc.stationId(), now, visitTasks));
                }
            }
            routes.add(new DriverRoute(cand.driverId(), selectedNodes, plannedVisits, 0L, 0L));
        }
        return routes;
    }

    private static Map<StationWorkKey, Integer> computeNewAssignedQuantities(
            List<ValidatedDriverRoute> newRoutes,
            PlanningSnapshot snapshot,
            List<RoutePlanGuard.ExcludedDriver> excludedDrivers) {
        Map<StationWorkKey, Integer> assigned = new HashMap<>(snapshot.nonRoutePreservedAssignedByKey());
        for (ValidatedDriverRoute route : newRoutes) {
            for (ValidatedVisit v : route.visits()) {
                if (v.placeType() != PlaceType.STATION || v.stationId() == null) {
                    continue;
                }
                for (ValidatedTask t : v.tasks()) {
                    if (t.workType() != TaskWorkType.CENTER_UNLOAD
                            && (t.nodeId() == null
                                    || !snapshot.manualWorkingLockedNodeIds().contains(t.nodeId()))) {
                        assigned.merge(new StationWorkKey(v.stationId(), t.workType()), t.quantity(), Integer::sum);
                    }
                }
            }
        }
        Map<String, TaskNode> taskById = new HashMap<>(snapshot.tasks().size());
        for (TaskNode tn : snapshot.tasks()) {
            taskById.put(tn.nodeId(), tn);
        }
        for (RoutePlanGuard.ExcludedDriver ex : excludedDrivers) {
            String driverId = ex.driver().driverId();
            String lockedId = ex.driver().lockedNodeId();
            if (lockedId != null && !snapshot.manualWorkingLockedNodeIds().contains(lockedId)) {
                TaskNode locked = taskById.get(lockedId);
                if (locked != null) {
                    assigned.merge(
                            new StationWorkKey(locked.stationId(), locked.workType()), locked.quantity(), Integer::sum);
                }
            }
            for (ExcludedDriverTaskSpec spec :
                    snapshot.uncoveredHeadTasksByDriver().getOrDefault(driverId, List.of())) {
                assigned.merge(
                        new StationWorkKey(spec.stationId(), spec.workType()), spec.remainingQty(), Integer::sum);
            }
            for (TaskNode tn : snapshot.tailNodesByDriver().getOrDefault(driverId, List.of())) {
                assigned.merge(new StationWorkKey(tn.stationId(), tn.workType()), tn.quantity(), Integer::sum);
            }
        }
        return assigned;
    }

    private static boolean isPartialRegressed(
            Map<StationWorkKey, Integer> preservedAssigned,
            Map<StationWorkKey, Integer> newAssigned,
            Map<StationWorkKey, Integer> demandPriorityByKey) {
        int[] gainByPriority = new int[4];
        int[] lossByPriority = new int[4];
        Set<StationWorkKey> allKeys = new HashSet<>(preservedAssigned.keySet());
        allKeys.addAll(newAssigned.keySet());
        for (StationWorkKey key : allKeys) {
            int preserved = preservedAssigned.getOrDefault(key, 0);
            int assigned = newAssigned.getOrDefault(key, 0);
            if (assigned == preserved) {
                continue;
            }
            int priority = demandPriorityByKey.getOrDefault(key, StockJudgmentPolicy.PRIORITY_NORMAL);
            int bucket = Math.clamp(priority, 1, 3);
            if (assigned > preserved) {
                gainByPriority[bucket] += assigned - preserved;
            } else {
                lossByPriority[bucket] += preserved - assigned;
            }
        }
        if (lossByPriority[1] > 0) {
            return true;
        }
        if (lossByPriority[2] > 0 && gainByPriority[1] == 0) {
            return true;
        }
        return lossByPriority[3] > 0 && gainByPriority[1] + gainByPriority[2] == 0;
    }

    private static List<DroppedTask> buildIncrementalDroppedTasks(
            PlanningSnapshot snapshot, Map<StationWorkKey, Integer> preservedAssigned) {
        List<DroppedTask> dropped = new ArrayList<>();
        for (Map.Entry<StationWorkKey, Integer> entry :
                snapshot.totalDemandByKey().entrySet()) {
            StationWorkKey key = entry.getKey();
            int demand = entry.getValue();
            int existing = preservedAssigned.getOrDefault(key, 0);
            int extra = demand - existing;
            if (extra > 0) {
                int priority = snapshot.demandPriorityByKey().getOrDefault(key, StockJudgmentPolicy.PRIORITY_NORMAL);
                dropped.add(new DroppedTask(
                        "FB:" + key.stationId() + ":" + key.workType().name(),
                        key.stationId(),
                        key.workType(),
                        extra,
                        priority,
                        "CAPACITY"));
            }
        }
        return dropped;
    }

    private static String determineRoundResult(PlanningSnapshot snapshot) {
        if (snapshot.aiStationCount() > 0 && snapshot.legacyStationCount() == 0 && snapshot.holdStationCount() == 0) {
            return "AI_TARGET";
        }
        if (snapshot.holdStationCount() > 0 && snapshot.aiStationCount() == 0 && snapshot.legacyStationCount() == 0) {
            return "HOLD";
        }
        if (snapshot.legacyStationCount() > 0) {
            return "LEGACY_RULE";
        }
        return "AI_TARGET";
    }

    private static @Nullable String determineRoundReason(String roundResult, PlanningSnapshot snapshot) {
        if ("AI_TARGET".equals(roundResult)) {
            return null;
        }
        if ("HOLD".equals(roundResult)) {
            // ERD 3.13: judgment_round 보류 사유는 BASIS_MISSING(재고 기준 없음·만료)으로 매핑
            return "BASIS_MISSING";
        }
        // ERD 3.13: judgment_round 기존 규칙 사유는 TARGET_LATE / TARGET_INVALID / POLICY_UNAPPLIED로 매핑
        String raw = snapshot.dominantLegacyReason();
        if ("TARGET_INVALID".equals(raw) || "POLICY_UNAPPLIED".equals(raw)) {
            return raw;
        }
        return "TARGET_LATE";
    }

    private boolean hasFreshFieldStatusForRound(@Nullable OffsetDateTime effectiveRoundAt) {
        if (effectiveRoundAt == null) {
            return false;
        }
        OffsetDateTime latest = jdbc.sql("""
                select max(ts) from (
                    select max(stock_as_of) as ts from station_status
                    union all
                    select max(snapshot_at) as ts from recovery_target
                ) latest
                """)
                .query((rs, idx) -> rs.getObject(1, OffsetDateTime.class))
                .optional()
                .orElse(null);
        return latest != null && !latest.isBefore(effectiveRoundAt);
    }

    private static List<TaskNode> filterAndDeductExcludedDriverTasks(
            PlanningSnapshot snapshot,
            List<RoutePlanGuard.ExcludedDriver> excludedDrivers,
            Map<String, List<String>> adjustedBikesByNodeId) {
        if (excludedDrivers.isEmpty()) {
            return snapshot.tasks();
        }
        Set<String> excludedLockedNodeIds = new HashSet<>();
        Map<StationWorkKey, Integer> excludedNormalQty = new HashMap<>();
        Set<String> excludedBrokenBikes = new HashSet<>();
        for (RoutePlanGuard.ExcludedDriver exDriver : excludedDrivers) {
            if (exDriver.driver().lockedNodeId() != null) {
                excludedLockedNodeIds.add(exDriver.driver().lockedNodeId());
            }
            for (ExcludedDriverTaskSpec spec : snapshot.uncoveredHeadTasksByDriver()
                    .getOrDefault(exDriver.driver().driverId(), List.of())) {
                if (spec.workType() == TaskWorkType.NORMAL_DEPLOY || spec.workType() == TaskWorkType.NORMAL_COLLECT) {
                    excludedNormalQty.merge(
                            new StationWorkKey(spec.stationId(), spec.workType()), spec.remainingQty(), Integer::sum);
                } else if (spec.workType() == TaskWorkType.BROKEN_RECOVER) {
                    excludedBrokenBikes.addAll(spec.bikeNos());
                }
            }
        }

        List<TaskNode> result = new ArrayList<>(snapshot.tasks().size());
        for (TaskNode node : snapshot.tasks()) {
            if (excludedLockedNodeIds.contains(node.nodeId())) {
                continue;
            }
            if ((node.nodeId().startsWith("N:") || node.nodeId().startsWith("H:"))
                    && (node.workType() == TaskWorkType.NORMAL_DEPLOY
                            || node.workType() == TaskWorkType.NORMAL_COLLECT)) {
                StationWorkKey key = new StationWorkKey(node.stationId(), node.workType());
                int toDeduct = excludedNormalQty.getOrDefault(key, 0);
                if (toDeduct > 0) {
                    int deductNow = Math.min(toDeduct, node.quantity());
                    excludedNormalQty.put(key, toDeduct - deductNow);
                    int keptQty = node.quantity() - deductNow;
                    if (keptQty > 0) {
                        result.add(new TaskNode(
                                node.nodeId(),
                                node.stationId(),
                                node.location(),
                                node.workType(),
                                keptQty,
                                node.priority(),
                                node.previous(),
                                node.serviceSeconds()));
                    }
                    continue;
                }
            } else if (node.nodeId().startsWith("B:") && node.workType() == TaskWorkType.BROKEN_RECOVER) {
                List<String> origBikes = adjustedBikesByNodeId.getOrDefault(node.nodeId(), List.of());
                if (!excludedBrokenBikes.isEmpty() && !origBikes.isEmpty()) {
                    List<String> remainingBikes = origBikes.stream()
                            .filter(b -> !excludedBrokenBikes.contains(b))
                            .toList();
                    if (remainingBikes.isEmpty()) {
                        adjustedBikesByNodeId.remove(node.nodeId());
                        continue;
                    }
                    if (remainingBikes.size() != origBikes.size()) {
                        adjustedBikesByNodeId.put(node.nodeId(), remainingBikes);
                        result.add(new TaskNode(
                                node.nodeId(),
                                node.stationId(),
                                node.location(),
                                node.workType(),
                                remainingBikes.size(),
                                node.priority(),
                                node.previous(),
                                node.serviceSeconds()));
                        continue;
                    }
                }
            }
            result.add(node);
        }
        return result;
    }

    private static int estimateVisitNodeCount(
            List<OpenTaskRow> visitTasks,
            @Nullable StockJudgmentResult stJudgment,
            Set<String> coveredTaskIds,
            Map<StationWorkKey, Integer> coveredNormalQty,
            String stationId) {
        int nodes = 0;
        for (OpenTaskRow t : visitTasks) {
            int rem = Math.max(0, t.assignedQty() - t.doneQty());
            if (rem <= 0) {
                continue;
            }
            TaskWorkType wt = TaskWorkType.valueOf(t.workType());
            if (wt == TaskWorkType.CENTER_UNLOAD) {
                continue;
            }
            if (coveredTaskIds.contains(t.taskId())) {
                // 이미 L:* 잠금 노드로 1노드가 생성된 경우 비용에 포함
                nodes += 1;
                continue;
            }
            if (wt == TaskWorkType.NORMAL_DEPLOY && stJudgment != null && stJudgment.cancelUnstartedDeploy()) {
                continue;
            }
            if (wt == TaskWorkType.NORMAL_COLLECT && stJudgment != null && stJudgment.cancelUnstartedCollect()) {
                continue;
            }
            int effectiveQty = rem;
            if ((wt == TaskWorkType.NORMAL_DEPLOY || wt == TaskWorkType.NORMAL_COLLECT)
                    && stJudgment != null
                    && stJudgment.appliedRule() != AppliedRule.HOLD) {
                int allowed = Math.max(
                        0,
                        stJudgment.requiredQty() - coveredNormalQty.getOrDefault(new StationWorkKey(stationId, wt), 0));
                effectiveQty = Math.min(rem, allowed);
                if (effectiveQty <= 0) {
                    continue;
                }
            }
            nodes += StockJudgmentPolicy.split(effectiveQty).size();
        }
        return nodes;
    }

    private static @Nullable String dominantReason(Map<RuleReason, Integer> counts) {
        return counts.entrySet().stream()
                .max(Map.Entry.<RuleReason, Integer>comparingByValue()
                        .thenComparing(e -> e.getKey().name()))
                .map(e -> e.getKey().name())
                .orElse(null);
    }

    private static double straightMeters(Coordinate a, Coordinate b) {
        double lat1 = Math.toRadians(a.latitude());
        double lat2 = Math.toRadians(b.latitude());
        double dLat = Math.sin((lat1 - lat2) / 2.0);
        double dLon = Math.sin((Math.toRadians(a.longitude()) - Math.toRadians(b.longitude())) / 2.0);
        double h = dLat * dLat + Math.cos(lat1) * Math.cos(lat2) * dLon * dLon;
        return EARTH_DIAMETER_METERS * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }
}
