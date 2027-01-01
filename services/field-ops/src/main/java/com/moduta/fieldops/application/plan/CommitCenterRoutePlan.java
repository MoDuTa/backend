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
            String driverId, @Nullable String activeSessionId) {}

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

    private record DriverPlanContext(
            String driverId,
            String sessionId,
            int maxFixedSeq,
            List<ValidatedVisit> applicableVisits,
            Map<String, Deque<OpenVisitRow>> reusableByKey,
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
        if (!command.sessionIdByDriver().isEmpty()) {
            List<String> sortedDriverIds =
                    command.sessionIdByDriver().keySet().stream().sorted().toList();
            List<ActiveDriverRow> driverRows = jdbc.sql("""
                    select driver_id, active_session_id
                      from driver
                     where driver_id in (:ids)
                     order by driver_id
                       for share
                    """)
                    .param("ids", sortedDriverIds)
                    .query(ActiveDriverRow.class)
                    .list();
            for (ActiveDriverRow dr : driverRows) {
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
        Map<StationWorkKey, Deque<OpenTaskRow>> unassignedAutoByKey = new HashMap<>();
        for (OpenTaskRow t : openTasks) {
            if (t.visitId() != null) {
                tasksByVisit
                        .computeIfAbsent(t.visitId(), k -> new ArrayList<>())
                        .add(t);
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

        // 3. 기사별 반영 계획 준비 (계산 중 종료된 세션 기사는 제외)
        List<DriverPlanContext> contexts = new ArrayList<>();
        for (ValidatedDriverRoute route : command.routes()) {
            String driverId = route.driverId();
            String expectedSession = command.sessionIdByDriver().get(driverId);
            String liveSession = activeSessionByDriver.get(driverId);
            if (expectedSession == null || liveSession == null || !expectedSession.equals(liveSession)) {
                continue;
            }

            List<OpenVisitRow> driverVisits = visitsByDriver.getOrDefault(driverId, List.of());
            Set<String> fixedStations = new HashSet<>();
            int maxFixedSeq = 0;
            List<OpenVisitRow> replaceablePlanned = new ArrayList<>();

            for (OpenVisitRow v : driverVisits) {
                boolean isFixed = "WORKING".equals(v.status())
                        || "MANUAL".equals(v.origin())
                        || lockedPlannedVisitIds.contains(v.visitId())
                        || (v.stationId() != null && preservedStations.contains(v.stationId()));
                if (isFixed) {
                    if (v.stationId() != null) {
                        fixedStations.add(v.stationId());
                    }
                    maxFixedSeq = Math.max(maxFixedSeq, v.visitSeq());
                } else if ("PLANNED".equals(v.status()) && "AUTO".equals(v.origin())) {
                    replaceablePlanned.add(v);
                }
            }
            replaceablePlanned.sort(Comparator.comparingInt(OpenVisitRow::visitSeq));

            String oldFirstPlannedVisitId = replaceablePlanned.stream()
                    .filter(v -> "STATION".equals(v.placeType()) && v.stationId() != null)
                    .map(OpenVisitRow::visitId)
                    .findFirst()
                    .orElse(null);

            List<ValidatedVisit> applicableVisits = new ArrayList<>();
            for (ValidatedVisit v : route.visits()) {
                if (v.placeType() == PlaceType.STATION
                        && v.stationId() != null
                        && (preservedStations.contains(v.stationId()) || fixedStations.contains(v.stationId()))) {
                    continue;
                }
                applicableVisits.add(v);
            }

            // 재사용 가능한 기존 PLANNED 방문을 Deque로 구성 (중간 CENTER 2회 이상 시 1회씩 소비)
            Map<String, Deque<OpenVisitRow>> reusableByKey = new HashMap<>();
            for (OpenVisitRow v : replaceablePlanned) {
                reusableByKey
                        .computeIfAbsent(visitMatchKey(v.placeType(), v.stationId()), k -> new ArrayDeque<>())
                        .addLast(v);
            }
            Map<String, Integer> matchCountByKey = new HashMap<>();
            for (ValidatedVisit v : applicableVisits) {
                matchCountByKey.merge(visitMatchKey(v.placeType().name(), v.stationId()), 1, Integer::sum);
            }
            Set<String> keptVisitIds = new HashSet<>();
            for (Map.Entry<String, Deque<OpenVisitRow>> entry : reusableByKey.entrySet()) {
                int need = matchCountByKey.getOrDefault(entry.getKey(), 0);
                int taken = 0;
                for (OpenVisitRow candidate : entry.getValue()) {
                    if (taken >= need) {
                        break;
                    }
                    keptVisitIds.add(candidate.visitId());
                    taken++;
                }
            }

            List<OpenVisitRow> obsoleteVisits = replaceablePlanned.stream()
                    .filter(v -> !keptVisitIds.contains(v.visitId()))
                    .toList();

            String newFirstStationId = applicableVisits.stream()
                    .filter(v -> v.placeType() == PlaceType.STATION && v.stationId() != null)
                    .map(ValidatedVisit::stationId)
                    .findFirst()
                    .orElse(null);

            contexts.add(new DriverPlanContext(
                    driverId,
                    liveSession,
                    maxFixedSeq,
                    applicableVisits,
                    reusableByKey,
                    obsoleteVisits,
                    oldFirstPlannedVisitId,
                    newFirstStationId));
        }

        // 4-1. 1단계(전체 기사 공통): 폐기할 PLANNED 방문·작업 취소 및 PENDING task_bike 일괄 해제
        // (다른 기사로 고장 자전거가 이동할 때 uq_tbike_pending 충돌로 누락되는 것을 방지)
        for (DriverPlanContext ctx : contexts) {
            for (OpenVisitRow obsolete : ctx.obsoleteVisits()) {
                int canceled = jdbc.sql("""
                        update visit
                           set status = 'CANCELED',
                               closed_at = :now,
                               close_reason = 'PLAN_UPDATED'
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

                boolean isFirstObsolete = obsolete.visitId().equals(ctx.oldFirstPlannedVisitId());
                for (OpenTaskRow ot : tasksByVisit.getOrDefault(obsolete.visitId(), List.of())) {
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
                    releasePendingBikes(ot.taskId(), now);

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

        // 4-2. 2단계(전체 기사 공통): 새 방문 반영(재사용 갱신 또는 신규 삽입) 및 작업·task_bike 동기화
        for (DriverPlanContext ctx : contexts) {
            int nextSeq = ctx.maxFixedSeq();
            for (ValidatedVisit visit : ctx.applicableVisits()) {
                nextSeq++;
                String matchKey = visitMatchKey(visit.placeType().name(), visit.stationId());
                Deque<OpenVisitRow> pool = ctx.reusableByKey().get(matchKey);
                OpenVisitRow existing = pool != null ? pool.pollFirst() : null;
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
                    } else {
                        OpenTaskRow reusableUnassigned =
                                pollUnassigned(unassignedAutoByKey, visit.stationId(), task.workType());
                        if (reusableUnassigned != null) {
                            int newAssignedQty = reusableUnassigned.doneQty() + task.quantity();
                            long taskAssignSeq = reusableUnassigned.assignSeq() + 1L;
                            String cause = "COOLDOWN".equals(reusableUnassigned.unassignedReason()) ? "SKIP" : "AUTO";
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
                            if (task.workType() == TaskWorkType.BROKEN_RECOVER) {
                                syncTaskBikes(
                                        reusableUnassigned.taskId(), task.bikeNos(), command.reportByBikeNo(), now);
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
                }

                // 기존 방문에 남아 있던 불필요 작업 유형 취소 + 해제 알림
                if (existing != null) {
                    for (OpenTaskRow et : tasksByVisit.getOrDefault(existing.visitId(), List.of())) {
                        if (!keptTaskTypes.contains(et.workType()) && "AUTO".equals(et.origin())) {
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

        int unassignedQty = 0;
        for (Map.Entry<StationWorkKey, UnassignedAggregate> entry : unassignedByKey.entrySet()) {
            StationWorkKey key = entry.getKey();
            UnassignedAggregate agg = entry.getValue();
            unassignedQty += agg.quantity();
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
                        .param("assignedQty", existingUnassigned.doneQty() + agg.quantity())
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
                        .param("assignedQty", agg.quantity())
                        .param("priority", agg.priority())
                        .param("appliedRule", appliedRule)
                        .param("reason", agg.erdReason())
                        .update();
            }
        }

        // 5-2. 필요 해소로 더 이상 배정/미배정 목록에 없는 이전 회차 미배정 AUTO 작업 정리
        for (Map.Entry<StationWorkKey, Deque<OpenTaskRow>> entry : unassignedAutoByKey.entrySet()) {
            if (preservedStations.contains(entry.getKey().stationId())) {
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

        // 6. 센터 계획 버전·확정 시각 갱신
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

    private void syncTaskBikes(
            String taskId, List<String> targetBikeNos, Map<String, BikeReportInfo> reportByBikeNo, OffsetDateTime now) {
        if (targetBikeNos.isEmpty()) {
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
                .param("bikes", targetBikeNos)
                .update();

        for (String bikeNo : targetBikeNos) {
            BikeReportInfo info = reportByBikeNo.get(bikeNo);
            jdbc.sql("""
                    insert into task_bike(task_id, bike_no, report_id, report_summary, status)
                    select :taskId, :bikeNo, :reportId, :reportSummary, 'PENDING'
                     where not exists (
                         select 1 from task_bike b where b.bike_no = :bikeNo and b.status = 'PENDING'
                     )
                    on conflict (task_id, bike_no) do nothing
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
}
