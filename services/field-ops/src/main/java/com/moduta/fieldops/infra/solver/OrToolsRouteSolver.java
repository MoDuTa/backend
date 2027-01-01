package com.moduta.fieldops.infra.solver;

import com.google.ortools.Loader;
import com.google.ortools.constraintsolver.Assignment;
import com.google.ortools.constraintsolver.FirstSolutionStrategy;
import com.google.ortools.constraintsolver.LocalSearchMetaheuristic;
import com.google.ortools.constraintsolver.RoutingDimension;
import com.google.ortools.constraintsolver.RoutingIndexManager;
import com.google.ortools.constraintsolver.RoutingModel;
import com.google.ortools.constraintsolver.RoutingSearchParameters;
import com.google.ortools.constraintsolver.RoutingSearchStatus;
import com.google.ortools.constraintsolver.main;
import com.google.protobuf.Duration;
import com.moduta.fieldops.application.port.RouteSolver;
import jakarta.annotation.PostConstruct;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-FOP-09 OR-Tools 9.15 기반 센터별 노선 최적화 구현체(D-FOP-27, D-FOP-33, T08 v1.1). */
@Component
@RequiredArgsConstructor
public class OrToolsRouteSolver implements RouteSolver {
    private static final double EARTH_DIAMETER_METERS = 12_742_000.0;
    private static volatile boolean nativeLoaded = false;

    private final RouteSolverProperties properties;

    @PostConstruct
    void preloadNativeLibraries() {
        ensureNativeLoaded();
    }

    public static void ensureNativeLoaded() {
        if (nativeLoaded) {
            return;
        }
        synchronized (OrToolsRouteSolver.class) {
            if (!nativeLoaded) {
                Loader.loadNativeLibraries();
                nativeLoaded = true;
            }
        }
    }

    /** 직선거리(m) — 보호 반경(500m) 판정용 보정 전 실수 값. */
    public static double straightMeters(Coordinate a, Coordinate b) {
        double lat1 = Math.toRadians(a.latitude());
        double lat2 = Math.toRadians(b.latitude());
        double dLat = Math.sin((lat1 - lat2) / 2.0);
        double dLon = Math.sin((Math.toRadians(a.longitude()) - Math.toRadians(b.longitude())) / 2.0);
        double h = dLat * dLat + Math.cos(lat1) * Math.cos(lat2) * dLon * dLon;
        return EARTH_DIAMETER_METERS * Math.asin(Math.min(1.0, Math.sqrt(h)));
    }

    /** 보정 이동거리(m) — 직선거리 × 도로 보정 계수(1.3), Math.rint 짝수 반올림. */
    public long correctedMeters(Coordinate a, Coordinate b) {
        return (long) Math.rint(straightMeters(a, b) * properties.roadDetourFactor());
    }

    /** 간선 이동시간(초) — ceil(3.6 * 거리m / 속도kmh). */
    public long travelSeconds(long distanceMeters) {
        return (long) Math.ceil(3.6 * distanceMeters / properties.truckSpeedKmh());
    }

    /** 노드 미방문 벌점: 대당 계수 × 대수 + (기존 재탐색 노드면 500). */
    public long penaltyFor(TaskNode node) {
        long unit = switch (node.priority()) {
            case 1 -> properties.urgentPenaltyPerBike();
            case 2 -> properties.brokenPenaltyPerBike();
            default -> properties.normalPenaltyPerBike();
        };
        return unit * node.quantity() + (node.previous() ? properties.previousNodeBonusPenalty() : 0L);
    }

    /**
     * T08 5.1절 후보 선별: 보호 첫 노드 → 순위 → 기존 재탐색 → 최단 보정거리 → 대여소 키 → 노드 ID 순 정렬 후
     * 상한(전체 432 / 부분 108) 절단, 차량별 출발 가능성 예외(+1) 적용.
     */
    public List<TaskNode> selectCandidates(List<TaskNode> input, List<DriverState> fleet, SolveMode mode) {
        if (input.isEmpty() || fleet.isEmpty()) {
            return List.of();
        }
        Map<String, String> lockOwnerByNodeId = new HashMap<>();
        for (DriverState d : fleet) {
            String lock = d.lockedNodeId();
            if (lock != null) {
                lockOwnerByNodeId.putIfAbsent(lock, d.driverId());
            }
        }
        Map<String, Long> nearestByStation = new HashMap<>();
        for (TaskNode v : input) {
            nearestByStation.computeIfAbsent(
                    v.stationId(),
                    s -> fleet.stream()
                            .mapToLong(d -> correctedMeters(d.startLocation(), v.location()))
                            .min()
                            .orElse(0L));
        }

        List<TaskNode> sorted = new ArrayList<>(input);
        sorted.sort(Comparator.comparingInt((TaskNode v) -> lockOwnerByNodeId.containsKey(v.nodeId()) ? 0 : 1)
                .thenComparingInt(TaskNode::priority)
                .thenComparingInt(v -> v.previous() ? 0 : 1)
                .thenComparingLong(v -> nearestByStation.getOrDefault(v.stationId(), 0L))
                .thenComparing(TaskNode::stationId)
                .thenComparing(TaskNode::nodeId));

        int limit = mode == SolveMode.FULL ? properties.fullCandidateLimit() : properties.partialCandidateLimit();
        int cut = Math.min(sorted.size(), Math.max(lockOwnerByNodeId.size(), limit));
        List<TaskNode> chosen = new ArrayList<>(sorted.subList(0, cut));
        Set<String> chosenIds = new HashSet<>();
        for (TaskNode v : chosen) {
            chosenIds.add(v.nodeId());
        }

        // 차량별 출발 가능성 예외: 다른 기사에게 잠긴 노드는 제외하고, 바로 수행 가능한 노드가 없으면 탈락 목록 첫 실행 가능 노드 1개 추가
        for (DriverState d : fleet) {
            if (chosen.stream().noneMatch(v -> canStart(d, v, lockOwnerByNodeId))) {
                for (int i = cut; i < sorted.size(); i++) {
                    TaskNode candidate = sorted.get(i);
                    if (!chosenIds.contains(candidate.nodeId()) && canStart(d, candidate, lockOwnerByNodeId)) {
                        chosen.add(candidate);
                        chosenIds.add(candidate.nodeId());
                        break;
                    }
                }
            }
        }
        return List.copyOf(chosen);
    }

    @Override
    public RouteSolveResult solve(RouteSolveRequest request) {
        List<DriverState> fleet = request.drivers();
        List<TaskNode> input = request.tasks();

        if (input.isEmpty()) {
            List<DriverRoute> emptyRoutes = fleet.stream()
                    .map(d -> new DriverRoute(d.driverId(), List.of(), List.of(), 0L, 0L))
                    .toList();
            return new RouteSolveResult(SolveStatus.IDLE, emptyRoutes, List.of(), 0);
        }

        if (fleet.isEmpty()) {
            List<UnassignedTask> allNoDriver = input.stream()
                    .map(t -> new UnassignedTask(
                            t.nodeId(), t.stationId(), t.workType(), t.quantity(), UnassignedReason.NO_DRIVER))
                    .toList();
            return new RouteSolveResult(SolveStatus.NO_VEHICLE, List.of(), allNoDriver, 0);
        }

        ensureNativeLoaded();

        List<TaskNode> selected = selectCandidates(input, fleet, request.mode());
        Set<String> selectedIds = new HashSet<>();
        for (TaskNode v : selected) {
            selectedIds.add(v.nodeId());
        }

        List<UnassignedTask> unassigned = new ArrayList<>();
        for (TaskNode t : input) {
            if (!selectedIds.contains(t.nodeId())) {
                unassigned.add(new UnassignedTask(
                        t.nodeId(), t.stationId(), t.workType(), t.quantity(), UnassignedReason.CANDIDATE_LIMIT));
            }
        }

        int n = selected.size();
        int k = fleet.size();
        List<Integer> unloadOwnerVehicles = new ArrayList<>();
        if (properties.enableIntermediateCenterUnload()) {
            for (int j = 0; j < k; j++) {
                if (fleet.get(j).brokenLoad() > 0) {
                    unloadOwnerVehicles.add(j);
                }
            }
        }

        // 인덱스 배치 (T08 5.2절):
        //   0 .. n-1             : 후보 작업 노드
        //   n .. n+u-1           : (선택적) 기사별 중간 센터 하차 노드
        //   n+u .. n+u+k-1       : 차량별 출발점
        //   n+u+k                : 소속 센터 종점(depot)
        int unloadStart = n;
        int unloadCount = unloadOwnerVehicles.size();
        int vehicleStartOffset = unloadStart + unloadCount;
        int depotNode = vehicleStartOffset + k;
        int size = depotNode + 1;

        int[] starts = new int[k];
        int[] ends = new int[k];
        Coordinate[] points = new Coordinate[size];
        long[] normalDelta = new long[size];
        long[] totalDelta = new long[size];
        long[] workSec = new long[size];
        Map<String, Integer> nodeIndexById = new HashMap<>();

        for (int i = 0; i < n; i++) {
            TaskNode v = selected.get(i);
            if (nodeIndexById.put(v.nodeId(), i) != null) {
                throw new IllegalArgumentException("duplicate nodeId: " + v.nodeId());
            }
            points[i] = v.location();
            normalDelta[i] = normalDelta(v);
            totalDelta[i] = totalDelta(v);
            workSec[i] = serviceSecondsFor(v);
        }
        for (int i = 0; i < unloadCount; i++) {
            int node = unloadStart + i;
            int owner = unloadOwnerVehicles.get(i);
            int brokenQty = fleet.get(owner).brokenLoad();
            points[node] = request.centerLocation();
            normalDelta[node] = 0L;
            totalDelta[node] = -brokenQty;
            workSec[node] = brokenQty * properties.serviceSecondsPerBike();
        }
        for (int j = 0; j < k; j++) {
            starts[j] = vehicleStartOffset + j;
            ends[j] = depotNode;
            points[vehicleStartOffset + j] = fleet.get(j).startLocation();
        }
        points[depotNode] = request.centerLocation();

        long[][] dist = new long[size][size];
        long[][] time = new long[size][size];
        for (int i = 0; i < size; i++) {
            for (int j = 0; j < size; j++) {
                dist[i][j] = i == j ? 0L : correctedMeters(points[i], points[j]);
                time[i][j] = (i == j ? 0L : travelSeconds(dist[i][j])) + workSec[i];
            }
        }

        RoutingIndexManager mgr = new RoutingIndexManager(size, k, starts, ends);
        RoutingModel routing = null;
        try {
            routing = new RoutingModel(mgr);
            // 기본 비용: 보정 이동거리(m)
            routing.setArcCostEvaluatorOfAllVehicles(routing.registerTransitMatrix(dist));

            // 정상 적재(0~15), 총 적재(0~15)
            routing.addDimension(
                    routing.registerUnaryTransitVector(normalDelta),
                    0L,
                    RouteSolverProperties.MAX_TRUCK_CAPACITY,
                    false,
                    "normal");
            routing.addDimension(
                    routing.registerUnaryTransitVector(totalDelta),
                    0L,
                    RouteSolverProperties.MAX_TRUCK_CAPACITY,
                    false,
                    "total");
            RoutingDimension normalDim = routing.getMutableDimension("normal");
            RoutingDimension totalDim = routing.getMutableDimension("total");
            for (int j = 0; j < k; j++) {
                DriverState t = fleet.get(j);
                normalDim.cumulVar(routing.start(j)).setValue(t.normalLoad());
                totalDim.cumulVar(routing.start(j)).setValue(t.normalLoad() + t.brokenLoad());
            }

            // 누적 시간(초): 대기 여유 0, 시작 0, 종점(센터 복귀)까지 min(7200, 남은 근무 초)
            long horizon = properties.maxHorizonSeconds();
            routing.addDimension(routing.registerTransitMatrix(time), 0L, horizon, true, "seconds");
            RoutingDimension secondsDim = routing.getMutableDimension("seconds");
            for (int j = 0; j < k; j++) {
                long maxShift = Math.min(horizon, Math.max(0L, fleet.get(j).remainingShiftSeconds()));
                secondsDim.cumulVar(routing.end(j)).setMax(maxShift);
            }

            // 경로 길이(간선 수) + 균형 항(globalSpanCostCoefficient = 100)
            long maxLegs =
                    request.mode() == SolveMode.FULL ? (long) n + unloadCount + 1L : properties.partialHeadSize() + 1L;
            routing.addConstantDimension(1L, maxLegs, true, "legs");
            routing.getMutableDimension("legs").setGlobalSpanCostCoefficient(properties.legsSpanCostCoefficient());

            // 작업 노드별 미방문 벌점 & 건너뛰기 금지
            for (int i = 0; i < n; i++) {
                long ix = mgr.nodeToIndex(i);
                TaskNode v = selected.get(i);
                routing.addDisjunction(new long[] {ix}, penaltyFor(v));
                for (int j = 0; j < k; j++) {
                    if (fleet.get(j).cooldownStationIds().contains(v.stationId())) {
                        routing.vehicleVar(ix).removeValue(j);
                    }
                }
            }

            // 선택적 중간 센터 하차 노드(운영 옵션 활성 시)
            for (int i = 0; i < unloadCount; i++) {
                long ix = mgr.nodeToIndex(unloadStart + i);
                int owner = unloadOwnerVehicles.get(i);
                routing.addDisjunction(new long[] {ix}, 0L);
                for (int j = 0; j < k; j++) {
                    if (j != owner) {
                        routing.vehicleVar(ix).removeValue(j);
                    }
                }
            }

            // 첫 방문 보호 고정(lockedNodeId)
            for (int j = 0; j < k; j++) {
                String lock = fleet.get(j).lockedNodeId();
                if (lock == null) {
                    continue;
                }
                Integer lockedNode = nodeIndexById.get(lock);
                if (lockedNode == null) {
                    throw new IllegalArgumentException("missing lock: " + lock);
                }
                routing.nextVar(routing.start(j)).setValue(mgr.nodeToIndex(lockedNode));
            }

            RoutingSearchParameters params = buildSearchParameters(request.mode());
            Assignment sol = routing.solveWithParameters(params);

            if (sol == null) {
                SolveStatus failStatus = routing.status() == RoutingSearchStatus.Value.ROUTING_FAIL_TIMEOUT
                        ? SolveStatus.TIMEOUT
                        : SolveStatus.NO_SOLUTION;
                UnassignedReason failReason =
                        failStatus == SolveStatus.TIMEOUT ? UnassignedReason.TIME_LIMIT : UnassignedReason.NO_SOLUTION;
                for (TaskNode t : selected) {
                    unassigned.add(
                            new UnassignedTask(t.nodeId(), t.stationId(), t.workType(), t.quantity(), failReason));
                }
                return new RouteSolveResult(failStatus, List.of(), unassigned, n);
            }

            // 해 추출 + 말단 불필요 중간 하차 제거 + 연속 동일 대여소 방문 묶음
            record RawLeg(int node, OffsetDateTime etaAt, long legDistMeters, long legTravelSeconds) {}
            List<DriverRoute> routes = new ArrayList<>(k);
            for (int j = 0; j < k; j++) {
                DriverState driver = fleet.get(j);
                OffsetDateTime startAt = effectiveStartAt(driver, request.now());
                List<RawLeg> legs = new ArrayList<>();
                long index = routing.start(j);
                while (!routing.isEnd(index)) {
                    long next = sol.value(routing.nextVar(index));
                    int fromNode = mgr.indexToNode(index);
                    int toNode = mgr.indexToNode(next);
                    if (!routing.isEnd(next)) {
                        long arrivalSec = sol.value(secondsDim.cumulVar(next));
                        OffsetDateTime etaAt = startAt.plusSeconds(arrivalSec);
                        long dMeters = dist[fromNode][toNode];
                        long tSec = travelSeconds(dMeters);
                        legs.add(new RawLeg(toNode, etaAt, dMeters, tSec));
                    }
                    index = next;
                }
                while (!legs.isEmpty() && legs.getLast().node() >= unloadStart) {
                    legs.removeLast();
                }

                List<TaskNode> selectedNodes = new ArrayList<>();
                List<PlannedVisit> visits = new ArrayList<>();
                long totalDist = 0L;
                long totalTravel = 0L;
                for (RawLeg leg : legs) {
                    totalDist += leg.legDistMeters();
                    totalTravel += leg.legTravelSeconds();
                    if (leg.node() < unloadStart) {
                        TaskNode task = selected.get(leg.node());
                        selectedNodes.add(task);
                        appendStationTask(visits, task, leg.etaAt());
                    } else {
                        int brokenQty = driver.brokenLoad();
                        visits.add(new PlannedVisit(
                                PlaceType.CENTER,
                                null,
                                leg.etaAt(),
                                List.of(new PlannedTask(null, TaskWorkType.CENTER_UNLOAD, brokenQty, 2))));
                    }
                }
                if (!legs.isEmpty()) {
                    long returnDist = dist[legs.getLast().node()][depotNode];
                    totalDist += returnDist;
                    totalTravel += travelSeconds(returnDist);
                }
                routes.add(new DriverRoute(driver.driverId(), selectedNodes, visits, totalDist, totalTravel));
            }

            // 미배정 작업 추출
            for (int i = 0; i < n; i++) {
                long ix = mgr.nodeToIndex(i);
                if (sol.value(routing.nextVar(ix)) == ix) {
                    TaskNode t = selected.get(i);
                    UnassignedReason reason = classifyDroppedReason(t, fleet);
                    unassigned.add(new UnassignedTask(t.nodeId(), t.stationId(), t.workType(), t.quantity(), reason));
                }
            }

            return new RouteSolveResult(SolveStatus.OK, routes, unassigned, n);
        } finally {
            if (routing != null) {
                routing.delete();
            }
            mgr.delete();
        }
    }

    private static boolean canStart(DriverState d, TaskNode v, Map<String, String> lockOwnerByNodeId) {
        String lockOwner = lockOwnerByNodeId.get(v.nodeId());
        if (lockOwner != null && !lockOwner.equals(d.driverId())) {
            return false;
        }
        if (d.cooldownStationIds().contains(v.stationId())) {
            return false;
        }
        int deploy = v.workType() == TaskWorkType.NORMAL_DEPLOY ? v.quantity() : 0;
        return d.normalLoad() >= deploy
                && d.normalLoad() + d.brokenLoad() + totalDelta(v) <= RouteSolverProperties.MAX_TRUCK_CAPACITY;
    }

    private long serviceSecondsFor(TaskNode task) {
        Integer explicit = task.serviceSeconds();
        return explicit != null ? explicit : task.quantity() * properties.serviceSecondsPerBike();
    }

    private static int normalDelta(TaskNode v) {
        return switch (v.workType()) {
            case NORMAL_COLLECT -> v.quantity();
            case NORMAL_DEPLOY -> -v.quantity();
            case BROKEN_RECOVER, CENTER_UNLOAD -> 0;
        };
    }

    private static int totalDelta(TaskNode v) {
        return switch (v.workType()) {
            case NORMAL_COLLECT, BROKEN_RECOVER -> v.quantity();
            case NORMAL_DEPLOY -> -v.quantity();
            case CENTER_UNLOAD -> 0;
        };
    }

    private static OffsetDateTime effectiveStartAt(DriverState driver, OffsetDateTime now) {
        OffsetDateTime scheduled = driver.scheduledDepartureAt();
        if (scheduled != null && !driver.hasStartedWorkInSession() && now.isBefore(scheduled)) {
            return scheduled;
        }
        return now;
    }

    private static void appendStationTask(List<PlannedVisit> visits, TaskNode task, OffsetDateTime etaAt) {
        PlannedTask planned = new PlannedTask(task.nodeId(), task.workType(), task.quantity(), task.priority());
        if (!visits.isEmpty()) {
            PlannedVisit last = visits.getLast();
            if (last.placeType() == PlaceType.STATION && task.stationId().equals(last.stationId())) {
                List<PlannedTask> merged = new ArrayList<>(last.tasks());
                merged.add(planned);
                visits.set(
                        visits.size() - 1, new PlannedVisit(PlaceType.STATION, last.stationId(), last.etaAt(), merged));
                return;
            }
        }
        visits.add(new PlannedVisit(PlaceType.STATION, task.stationId(), etaAt, List.of(planned)));
    }

    private static UnassignedReason classifyDroppedReason(TaskNode task, List<DriverState> fleet) {
        boolean allBanned = fleet.stream().allMatch(d -> d.cooldownStationIds().contains(task.stationId()));
        if (allBanned) {
            return UnassignedReason.COOLDOWN;
        }
        return UnassignedReason.UNASSIGNED;
    }

    private RoutingSearchParameters buildSearchParameters(SolveMode mode) {
        long limitMs =
                mode == SolveMode.FULL ? properties.fullSearchTimeLimitMs() : properties.partialSearchTimeLimitMs();
        RoutingSearchParameters.Builder builder = main.defaultRoutingSearchParameters().toBuilder()
                .setFirstSolutionStrategy(FirstSolutionStrategy.Value.valueOf(properties.firstSolutionStrategy()))
                .setLocalSearchMetaheuristic(
                        LocalSearchMetaheuristic.Value.valueOf(properties.localSearchMetaheuristic()))
                .setTimeLimit(Duration.newBuilder()
                        .setSeconds(limitMs / 1000L)
                        .setNanos((int) ((limitMs % 1000L) * 1_000_000L))
                        .build());
        if (properties.solutionLimit() > 0) {
            builder.setSolutionLimit(properties.solutionLimit());
        }
        return builder.build();
    }
}
