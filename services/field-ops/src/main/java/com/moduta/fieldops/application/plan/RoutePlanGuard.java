package com.moduta.fieldops.application.plan;

import com.moduta.fieldops.application.port.RouteSolver.Coordinate;
import com.moduta.fieldops.application.port.RouteSolver.DriverRoute;
import com.moduta.fieldops.application.port.RouteSolver.DriverState;
import com.moduta.fieldops.application.port.RouteSolver.PlaceType;
import com.moduta.fieldops.application.port.RouteSolver.PlannedTask;
import com.moduta.fieldops.application.port.RouteSolver.PlannedVisit;
import com.moduta.fieldops.application.port.RouteSolver.TaskNode;
import com.moduta.fieldops.application.port.RouteSolver.TaskWorkType;
import com.moduta.fieldops.application.port.RouteSolver.UnassignedReason;
import com.moduta.fieldops.application.port.RouteSolver.UnassignedTask;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 노선 계산 전 기사 사전 필터링과 계산 결과 후처리·꼬리 재검증·비연속 재방문 차단(T08 3.2·6·7.1절). */
public final class RoutePlanGuard {
    private static final double EARTH_DIAMETER_METERS = 12_742_000.0;
    private static final int MAX_TRUCK_CAPACITY = 15;
    private static final double ARRIVAL_PROTECTION_METERS = 500.0;

    private RoutePlanGuard() {}

    public record RoutingParameters(
            double roadDetourFactor, double truckSpeedKmh, long serviceSecondsPerBike, long maxHorizonSeconds) {
        public static RoutingParameters t08Defaults() {
            return new RoutingParameters(1.3, 20.0, 60L, 7_200L);
        }
    }

    public record DriverPreFilterResult(List<DriverState> feasibleDrivers, List<ExcludedDriver> excludedDrivers) {
        public DriverPreFilterResult {
            feasibleDrivers = List.copyOf(feasibleDrivers);
            excludedDrivers = List.copyOf(excludedDrivers);
        }
    }

    public record ExcludedDriver(DriverState driver, ExclusionReason reason) {}

    public enum ExclusionReason {
        INSUFFICIENT_RETURN_TIME,
        LOCKED_NODE_MISSING,
        LOCKED_NODE_INFEASIBLE
    }

    public record ValidatedTask(
            @Nullable String nodeId, TaskWorkType workType, int quantity, int priority, List<String> bikeNos) {
        public ValidatedTask {
            bikeNos = List.copyOf(bikeNos);
        }
    }

    public record ValidatedVisit(
            PlaceType placeType,
            @Nullable String stationId,
            OffsetDateTime etaAt,
            boolean arrivalProtected,
            List<ValidatedTask> tasks) {
        public ValidatedVisit {
            tasks = List.copyOf(tasks);
        }
    }

    public record ValidatedDriverRoute(
            String driverId,
            List<ValidatedVisit> visits,
            @Nullable OffsetDateTime appliedScheduledDepartureAt) {
        public ValidatedDriverRoute {
            visits = List.copyOf(visits);
        }

        public ValidatedDriverRoute(String driverId, List<ValidatedVisit> visits) {
            this(driverId, visits, null);
        }
    }

    public record DroppedTask(
            String nodeId, String stationId, TaskWorkType workType, int quantity, int priority, String erdReason) {}

    public record PostValidationResult(List<ValidatedDriverRoute> routes, List<DroppedTask> droppedTasks) {
        public PostValidationResult {
            routes = List.copyOf(routes);
            droppedTasks = List.copyOf(droppedTasks);
        }
    }

    /**
     * 계산 전 기사별로 센터 복귀 가능 여부와 잠금 노드 수행 가능 여부를 확인한다(T08 3.2절).
     * 수행 불가 기사는 제외해 정상 기사의 배차 실패(`NO_SOLUTION`)를 막고, 제외 기사의 기존 작업은 보류 목록으로 보존한다.
     */
    public static DriverPreFilterResult filterFeasibleDrivers(
            List<DriverState> drivers, List<TaskNode> tasks, Coordinate centerLocation, RoutingParameters params) {
        Map<String, TaskNode> taskById = new HashMap<>(tasks.size());
        for (TaskNode t : tasks) {
            taskById.put(t.nodeId(), t);
        }

        List<DriverState> feasible = new ArrayList<>();
        List<ExcludedDriver> excluded = new ArrayList<>();
        long horizon = params.maxHorizonSeconds();

        for (DriverState d : drivers) {
            long maxShift = Math.min(horizon, Math.max(0L, d.remainingShiftSeconds()));
            long directReturnSec = travelSeconds(
                    correctedMeters(d.startLocation(), centerLocation, params.roadDetourFactor()),
                    params.truckSpeedKmh());
            if (directReturnSec > maxShift) {
                excluded.add(new ExcludedDriver(d, ExclusionReason.INSUFFICIENT_RETURN_TIME));
                continue;
            }

            String lockId = d.lockedNodeId();
            if (lockId != null) {
                TaskNode locked = taskById.get(lockId);
                if (locked == null) {
                    excluded.add(new ExcludedDriver(d, ExclusionReason.LOCKED_NODE_MISSING));
                    continue;
                }
                if (!canExecuteLockedNode(d, locked, centerLocation, maxShift, params)) {
                    excluded.add(new ExcludedDriver(d, ExclusionReason.LOCKED_NODE_INFEASIBLE));
                    continue;
                }
            }
            feasible.add(d);
        }

        return new DriverPreFilterResult(feasible, excluded);
    }

    /**
     * OR-Tools 해와 부분 갱신 꼬리(`tail`)를 합쳐 적재·복귀 시한·비연속 재방문(`A→B→A`)·작업 중 방문 중복을 검증한다.
     */
    public static PostValidationResult validateAndMergeRoutes(
            List<DriverState> drivers,
            List<DriverRoute> solvedRoutes,
            Map<String, List<TaskNode>> tailNodesByDriver,
            Map<String, String> workingStationByDriver,
            Map<String, List<String>> bikeNosByNodeId,
            Coordinate centerLocation,
            OffsetDateTime now,
            RoutingParameters params) {
        return validateAndMergeRoutes(
                drivers,
                solvedRoutes,
                tailNodesByDriver,
                workingStationByDriver,
                Map.of(),
                bikeNosByNodeId,
                centerLocation,
                now,
                params);
    }

    /**
     * OR-Tools 해와 부분 갱신 꼬리(`tail`)를 합쳐 적재·복귀 시한·비연속 재방문(`A→B→A`)·작업 중 방문 중복을 검증한다.
     *
     * <p>{@code workingNodeIdsByDriver}는 각 기사의 {@code WORKING} 방문에 이미 배정된 본인 작업 노드 ID 집합이다.
     * 진행 중 대여소에서는 {@code lockedNodeId}와 이 집합에 포함된 본인 작업만 허용하고,
     * 신규 노드나 타 기사의 기존 작업({@code previous=true})이 합쳐지는 것을 차단한다.
     */
    public static PostValidationResult validateAndMergeRoutes(
            List<DriverState> drivers,
            List<DriverRoute> solvedRoutes,
            Map<String, List<TaskNode>> tailNodesByDriver,
            Map<String, String> workingStationByDriver,
            Map<String, Set<String>> workingNodeIdsByDriver,
            Map<String, List<String>> bikeNosByNodeId,
            Coordinate centerLocation,
            OffsetDateTime now,
            RoutingParameters params) {
        Map<String, DriverRoute> routeByDriver = new HashMap<>(solvedRoutes.size());
        for (DriverRoute r : solvedRoutes) {
            routeByDriver.put(r.driverId(), r);
        }

        List<ValidatedDriverRoute> validatedRoutes = new ArrayList<>(drivers.size());
        List<DroppedTask> dropped = new ArrayList<>();

        for (DriverState driver : drivers) {
            DriverRoute solved = routeByDriver.get(driver.driverId());
            List<TaskNode> tail = tailNodesByDriver.getOrDefault(driver.driverId(), List.of());
            String workingStation = workingStationByDriver.get(driver.driverId());
            Set<String> workingNodeIds = workingNodeIdsByDriver.getOrDefault(driver.driverId(), Set.of());

            ValidatedDriverRoute validated = validateSingleDriver(
                    driver,
                    solved,
                    tail,
                    workingStation,
                    workingNodeIds,
                    bikeNosByNodeId,
                    centerLocation,
                    now,
                    params,
                    dropped);
            validatedRoutes.add(validated);
        }

        return new PostValidationResult(validatedRoutes, dropped);
    }

    /** 계산기 내부 미배정 사유를 ERD 3.17·API 명세서 코드(NO_DRIVER, CAPACITY, TIME_LIMIT, COOLDOWN)로 매핑한다. */
    public static String mapUnassignedReason(UnassignedReason reason) {
        return switch (reason) {
            case NO_DRIVER -> "NO_DRIVER";
            case COOLDOWN -> "COOLDOWN";
            case TIME_LIMIT -> "TIME_LIMIT";
            case CANDIDATE_LIMIT, NO_SOLUTION, UNASSIGNED -> "CAPACITY";
        };
    }

    public static List<DroppedTask> mapSolverUnassigned(
            List<UnassignedTask> solverUnassigned, Map<String, Integer> priorityByNodeId) {
        List<DroppedTask> result = new ArrayList<>(solverUnassigned.size());
        for (UnassignedTask u : solverUnassigned) {
            int priority = priorityByNodeId.getOrDefault(u.nodeId(), 3);
            result.add(new DroppedTask(
                    u.nodeId(), u.stationId(), u.workType(), u.quantity(), priority, mapUnassignedReason(u.reason())));
        }
        return List.copyOf(result);
    }

    private static ValidatedDriverRoute validateSingleDriver(
            DriverState driver,
            @Nullable DriverRoute solved,
            List<TaskNode> tail,
            @Nullable String workingStationId,
            Set<String> workingNodeIds,
            Map<String, List<String>> bikeNosByNodeId,
            Coordinate centerLocation,
            OffsetDateTime now,
            RoutingParameters params,
            List<DroppedTask> droppedOut) {
        OffsetDateTime startAt = effectiveStartAt(driver, now);
        OffsetDateTime appliedScheduledDepartureAt =
                driver.scheduledDepartureAt() != null && startAt.equals(driver.scheduledDepartureAt())
                        ? driver.scheduledDepartureAt()
                        : null;
        long maxShift = Math.min(params.maxHorizonSeconds(), Math.max(0L, driver.remainingShiftSeconds()));

        int normalLoad = driver.normalLoad();
        int brokenLoad = driver.brokenLoad();
        Coordinate currentLoc = driver.startLocation();
        long elapsedSec = 0L;

        List<Object> steps = new ArrayList<>();
        if (solved != null) {
            Map<String, TaskNode> solvedNodeById = new HashMap<>();
            for (TaskNode n : solved.selectedNodes()) {
                solvedNodeById.put(n.nodeId(), n);
            }
            for (PlannedVisit v : solved.visits()) {
                if (v.placeType() == PlaceType.CENTER) {
                    steps.add(PlaceType.CENTER);
                } else {
                    for (PlannedTask pt : v.tasks()) {
                        TaskNode node = pt.nodeId() != null ? solvedNodeById.get(pt.nodeId()) : null;
                        if (node != null) {
                            steps.add(node);
                        }
                    }
                }
            }
        }
        steps.addAll(tail);

        List<ValidatedVisit> visits = new ArrayList<>();
        Set<String> visitedStations = new HashSet<>();
        Set<String> allowedWorkingNodeIds = new HashSet<>(workingNodeIds);
        if (driver.lockedNodeId() != null) {
            allowedWorkingNodeIds.add(driver.lockedNodeId());
        }
        String lastStationId = null;

        for (int idx = 0; idx < steps.size(); idx++) {
            Object step = steps.get(idx);
            if (step == PlaceType.CENTER) {
                if (brokenLoad <= 0) {
                    continue;
                }
                long distToCenter = correctedMeters(currentLoc, centerLocation, params.roadDetourFactor());
                long travelSec = travelSeconds(distToCenter, params.truckSpeedKmh());
                long serviceSec = brokenLoad * params.serviceSecondsPerBike();
                if (elapsedSec + travelSec + serviceSec > maxShift) {
                    dropRemaining(steps, idx + 1, "TIME_LIMIT", workingNodeIds, droppedOut);
                    break;
                }
                OffsetDateTime etaAt = startAt.plusSeconds(elapsedSec + travelSec);
                visits.add(new ValidatedVisit(
                        PlaceType.CENTER,
                        null,
                        etaAt,
                        false,
                        List.of(new ValidatedTask(null, TaskWorkType.CENTER_UNLOAD, brokenLoad, 2, List.of()))));
                elapsedSec += travelSec + serviceSec;
                brokenLoad = 0;
                currentLoc = centerLocation;
                lastStationId = null;
                continue;
            }

            TaskNode node = (TaskNode) step;
            String stationId = node.stationId();

            // 건너뛰기 쿨다운(30분) 대여소는 꼬리(tail) 재검증에서도 차단
            if (driver.cooldownStationIds().contains(stationId)) {
                dropRemaining(steps, idx, "COOLDOWN", workingNodeIds, droppedOut);
                break;
            }

            // 비연속 재방문(A→B→A) 및 WORKING 대여소에 신규·타 기사 작업 추가/재방문 차단(uq_visit_open_station, T08 7.1절)
            // 단, 진행 중인 WORKING 대여소에서는 이 기사의 잠금 노드(lockedNodeId)와 본인 기존 배정 노드(workingNodeIds)만 선두 허용한다.
            // 작업 중 대여소에 추가 필요량(신규)이나 타 기사 노드가 붙은 경우에는 그 단일 노드만 미배정으로 빼고 뒤 방문은 유지한다.
            boolean isLeadingWorkingOwnNode = workingStationId != null
                    && workingStationId.equals(stationId)
                    && (visits.isEmpty() || workingStationId.equals(lastStationId))
                    && allowedWorkingNodeIds.contains(node.nodeId());
            if (!isLeadingWorkingOwnNode && stationId.equals(workingStationId)) {
                if (!workingNodeIds.contains(node.nodeId())) {
                    droppedOut.add(new DroppedTask(
                            node.nodeId(),
                            node.stationId(),
                            node.workType(),
                            node.quantity(),
                            node.priority(),
                            "CAPACITY"));
                }
                continue;
            }
            boolean isConsecutiveSameStation = stationId.equals(lastStationId);
            if (!isLeadingWorkingOwnNode && !isConsecutiveSameStation && visitedStations.contains(stationId)) {
                dropRemaining(steps, idx, "CAPACITY", workingNodeIds, droppedOut);
                break;
            }

            int nextNormal = normalLoad + normalDelta(node);
            int nextBroken = brokenLoad + brokenDelta(node);
            if (nextNormal < 0 || nextNormal + nextBroken > MAX_TRUCK_CAPACITY) {
                dropRemaining(steps, idx, "CAPACITY", workingNodeIds, droppedOut);
                break;
            }

            long legDist = correctedMeters(currentLoc, node.location(), params.roadDetourFactor());
            long travelSec = travelSeconds(legDist, params.truckSpeedKmh());
            long serviceSec = serviceSecondsFor(node, params);
            long returnDist = correctedMeters(node.location(), centerLocation, params.roadDetourFactor());
            long returnSec = travelSeconds(returnDist, params.truckSpeedKmh());
            if (elapsedSec + travelSec + serviceSec + returnSec > maxShift) {
                dropRemaining(steps, idx, "TIME_LIMIT", workingNodeIds, droppedOut);
                break;
            }

            OffsetDateTime etaAt = startAt.plusSeconds(elapsedSec + travelSec);
            boolean arrivalProtected = visits.isEmpty()
                    && node.nodeId().equals(driver.lockedNodeId())
                    && straightMeters(driver.startLocation(), node.location()) <= ARRIVAL_PROTECTION_METERS;
            List<String> bikes = bikeNosByNodeId.getOrDefault(node.nodeId(), List.of());

            appendOrMergeVisit(visits, node, etaAt, arrivalProtected, bikes);

            elapsedSec += travelSec + serviceSec;
            normalLoad = nextNormal;
            brokenLoad = nextBroken;
            currentLoc = node.location();
            visitedStations.add(stationId);
            lastStationId = stationId;
        }

        while (!visits.isEmpty() && visits.getLast().placeType() == PlaceType.CENTER) {
            visits.removeLast();
        }

        return new ValidatedDriverRoute(driver.driverId(), visits, appliedScheduledDepartureAt);
    }

    private static void appendOrMergeVisit(
            List<ValidatedVisit> visits,
            TaskNode node,
            OffsetDateTime etaAt,
            boolean arrivalProtected,
            List<String> bikes) {
        if (!visits.isEmpty()) {
            ValidatedVisit last = visits.getLast();
            if (last.placeType() == PlaceType.STATION && node.stationId().equals(last.stationId())) {
                List<ValidatedTask> mergedTasks = mergeVisitTask(last.tasks(), node, bikes);
                visits.set(
                        visits.size() - 1,
                        new ValidatedVisit(
                                PlaceType.STATION,
                                last.stationId(),
                                last.etaAt(),
                                last.arrivalProtected() || arrivalProtected,
                                mergedTasks));
                return;
            }
        }
        visits.add(new ValidatedVisit(
                PlaceType.STATION,
                node.stationId(),
                etaAt,
                arrivalProtected,
                List.of(new ValidatedTask(node.nodeId(), node.workType(), node.quantity(), node.priority(), bikes))));
    }

    private static List<ValidatedTask> mergeVisitTask(List<ValidatedTask> existing, TaskNode node, List<String> bikes) {
        List<ValidatedTask> merged = new ArrayList<>(existing);
        for (int i = 0; i < merged.size(); i++) {
            ValidatedTask prev = merged.get(i);
            if (prev.workType() == node.workType()) {
                Set<String> combinedBikes = new java.util.LinkedHashSet<>(prev.bikeNos());
                combinedBikes.addAll(bikes);
                merged.set(
                        i,
                        new ValidatedTask(
                                prev.nodeId(),
                                prev.workType(),
                                prev.quantity() + node.quantity(),
                                Math.min(prev.priority(), node.priority()),
                                List.copyOf(combinedBikes)));
                return merged;
            }
        }
        merged.add(new ValidatedTask(node.nodeId(), node.workType(), node.quantity(), node.priority(), bikes));
        return merged;
    }

    private static void dropRemaining(
            List<Object> steps,
            int fromIndex,
            String erdReason,
            Set<String> workingNodeIds,
            List<DroppedTask> droppedOut) {
        for (int i = fromIndex; i < steps.size(); i++) {
            Object step = steps.get(i);
            if (step instanceof TaskNode node && !workingNodeIds.contains(node.nodeId())) {
                droppedOut.add(new DroppedTask(
                        node.nodeId(), node.stationId(), node.workType(), node.quantity(), node.priority(), erdReason));
            }
        }
    }

    private static boolean canExecuteLockedNode(
            DriverState d, TaskNode locked, Coordinate centerLocation, long maxShift, RoutingParameters params) {
        if (d.cooldownStationIds().contains(locked.stationId())) {
            return false;
        }
        int nextNormal = d.normalLoad() + normalDelta(locked);
        int nextBroken = d.brokenLoad() + brokenDelta(locked);
        if (nextNormal < 0 || nextNormal + nextBroken > MAX_TRUCK_CAPACITY) {
            return false;
        }
        long toLockDist = correctedMeters(d.startLocation(), locked.location(), params.roadDetourFactor());
        long toLockSec = travelSeconds(toLockDist, params.truckSpeedKmh());
        long serviceSec = serviceSecondsFor(locked, params);
        long returnDist = correctedMeters(locked.location(), centerLocation, params.roadDetourFactor());
        long returnSec = travelSeconds(returnDist, params.truckSpeedKmh());
        return toLockSec + serviceSec + returnSec <= maxShift;
    }

    private static OffsetDateTime effectiveStartAt(DriverState driver, OffsetDateTime now) {
        OffsetDateTime scheduled = driver.scheduledDepartureAt();
        if (scheduled != null && !driver.hasStartedWorkInSession() && now.isBefore(scheduled)) {
            return scheduled;
        }
        return now;
    }

    private static int normalDelta(TaskNode node) {
        return switch (node.workType()) {
            case NORMAL_COLLECT -> node.quantity();
            case NORMAL_DEPLOY -> -node.quantity();
            case BROKEN_RECOVER, CENTER_UNLOAD -> 0;
        };
    }

    private static int brokenDelta(TaskNode node) {
        return node.workType() == TaskWorkType.BROKEN_RECOVER ? node.quantity() : 0;
    }

    private static long serviceSecondsFor(TaskNode node, RoutingParameters params) {
        Integer explicit = node.serviceSeconds();
        return explicit != null ? explicit : node.quantity() * params.serviceSecondsPerBike();
    }

    private static double straightMeters(Coordinate a, Coordinate b) {
        double lat1 = Math.toRadians(a.latitude());
        double lat2 = Math.toRadians(b.latitude());
        double dLat = Math.sin((lat1 - lat2) / 2.0);
        double dLon = Math.sin((Math.toRadians(a.longitude()) - Math.toRadians(b.longitude())) / 2.0);
        double h = dLat * dLat + Math.cos(lat1) * Math.cos(lat2) * dLon * dLon;
        return EARTH_DIAMETER_METERS * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }

    private static long correctedMeters(Coordinate a, Coordinate b, double detourFactor) {
        if (a.equals(b)) {
            return 0L;
        }
        return (long) Math.rint(straightMeters(a, b) * detourFactor);
    }

    private static long travelSeconds(long distanceMeters, double speedKmh) {
        return (long) Math.ceil(3.6 * distanceMeters / speedKmh);
    }
}
