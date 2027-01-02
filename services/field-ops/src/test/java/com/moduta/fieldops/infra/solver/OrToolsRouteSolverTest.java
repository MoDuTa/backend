package com.moduta.fieldops.infra.solver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.fieldops.application.port.RouteSolver.Coordinate;
import com.moduta.fieldops.application.port.RouteSolver.DriverRoute;
import com.moduta.fieldops.application.port.RouteSolver.DriverState;
import com.moduta.fieldops.application.port.RouteSolver.PlaceType;
import com.moduta.fieldops.application.port.RouteSolver.PlannedTask;
import com.moduta.fieldops.application.port.RouteSolver.PlannedVisit;
import com.moduta.fieldops.application.port.RouteSolver.RouteSolveRequest;
import com.moduta.fieldops.application.port.RouteSolver.SolveMode;
import com.moduta.fieldops.application.port.RouteSolver.SolveStatus;
import com.moduta.fieldops.application.port.RouteSolver.TaskNode;
import com.moduta.fieldops.application.port.RouteSolver.TaskWorkType;
import com.moduta.fieldops.application.port.RouteSolver.UnassignedReason;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** F-FOP-09 흐름 4, D-FOP-27, D-FOP-33, 서울 T08 v1.1 인수 시험 및 스모크 단위 테스트. */
class OrToolsRouteSolverTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final OffsetDateTime NOW = OffsetDateTime.of(2025, 7, 11, 8, 0, 0, 0, KST);
    private static final Coordinate DEPOT = new Coordinate(37.5, 127.0);
    private static final Coordinate STATION_A = new Coordinate(37.501, 127.0);

    private static OrToolsRouteSolver opsSolver() {
        return new OrToolsRouteSolver(RouteSolverProperties.defaults());
    }

    private static OrToolsRouteSolver t08Solver() {
        RouteSolverProperties d = RouteSolverProperties.defaults();
        return new OrToolsRouteSolver(new RouteSolverProperties(
                d.profile(),
                d.firstSolutionStrategy(),
                d.localSearchMetaheuristic(),
                d.fullCandidateLimit(),
                d.partialCandidateLimit(),
                d.partialHeadSize(),
                d.fullSearchTimeLimitMs(),
                d.partialSearchTimeLimitMs(),
                d.solutionLimit(),
                d.roadDetourFactor(),
                d.truckSpeedKmh(),
                d.serviceSecondsPerBike(),
                d.maxHorizonSeconds(),
                d.urgentPenaltyPerBike(),
                d.brokenPenaltyPerBike(),
                d.normalPenaltyPerBike(),
                d.previousNodeBonusPenalty(),
                d.legsSpanCostCoefficient(),
                false));
    }

    private static DriverState truck(int normal, int broken) {
        return new DriverState("truck-1", DEPOT, normal, broken, 7200, null, false, Set.of(), null);
    }

    private static TaskNode collect(String id, int qty, boolean previous) {
        return TaskNode.of(id, "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, qty, 3, previous);
    }

    private static TaskNode urgentDeploy(String id, int qty, boolean previous) {
        return TaskNode.of(id, "0101", STATION_A, TaskWorkType.NORMAL_DEPLOY, qty, 1, previous);
    }

    @Test
    @DisplayName("T08 8.1 공통 대조 4건: fixed-collect, retain-deploy, empty-truck, full-truck과 고정 5대 분할을 검증한다")
    void verifiesT08Section8CommonAlignmentCases() {
        var solver = t08Solver();

        // 거리 공식: (37.5, 127.0) -> (37.501, 127.0) = 145m, 이동 27초
        assertThat(solver.correctedMeters(DEPOT, STATION_A)).isEqualTo(145L);
        assertThat(solver.travelSeconds(145L)).isEqualTo(27L);

        // 1) fixed-collect: 차량 정상 7대, 후보 [5, 5] -> 5대 1개 배정, 5대 미배정
        var fixedCollect = solver.solve(new RouteSolveRequest(
                "001",
                DEPOT,
                NOW,
                SolveMode.FULL,
                List.of(truck(7, 0)),
                List.of(collect("a", 5, false), collect("b", 5, false))));
        assertThat(fixedCollect.status()).isEqualTo(SolveStatus.OK);
        assertThat(fixedCollect.routes().getFirst().selectedNodes()).hasSize(1);
        assertThat(fixedCollect.unassigned()).hasSize(1);

        // 고정 5대 분할: 정상 4·고장 7(빈칸 4), 수거 후보 5대 -> 0대 배정 (T05 여력 분할과 구분)
        var fixedNoSplit = solver.solve(new RouteSolveRequest(
                "001", DEPOT, NOW, SolveMode.FULL, List.of(truck(4, 7)), List.of(collect("a", 5, false))));
        assertThat(fixedNoSplit.status()).isEqualTo(SolveStatus.OK);
        assertThat(fixedNoSplit.routes().getFirst().selectedNodes()).isEmpty();

        // 2) retain-deploy: 차량 지점 A 위치, 정상 10, 기존 잠금 2 + 신규 [5, 3] -> 3개 모두 배정, 첫 노드 old 고정
        var workingTruck = new DriverState("truck-1", STATION_A, 10, 0, 7200, null, true, Set.of(), "old");
        var retainDeploy = solver.solve(new RouteSolveRequest(
                "001",
                DEPOT,
                NOW,
                SolveMode.FULL,
                List.of(workingTruck),
                List.of(urgentDeploy("old", 2, true), urgentDeploy("a", 5, false), urgentDeploy("b", 3, false))));
        assertThat(retainDeploy.status()).isEqualTo(SolveStatus.OK);
        var keptNodes = retainDeploy.routes().getFirst().selectedNodes();
        assertThat(keptNodes).hasSize(3);
        assertThat(keptNodes.getFirst().nodeId()).isEqualTo("old");
        assertThat(retainDeploy.unassigned()).isEmpty();

        // 3) empty-truck: 정상 0, 배치 후보 [5, 5] -> 0대 배정, 10대 미배정
        var emptyTruck = solver.solve(new RouteSolveRequest(
                "001",
                DEPOT,
                NOW,
                SolveMode.FULL,
                List.of(truck(0, 0)),
                List.of(urgentDeploy("a", 5, false), urgentDeploy("b", 5, false))));
        assertThat(emptyTruck.status()).isEqualTo(SolveStatus.OK);
        assertThat(emptyTruck.routes().getFirst().selectedNodes()).isEmpty();
        assertThat(emptyTruck.unassigned()).hasSize(2);

        // 4) full-truck: 정상 15, 긴급 수거 5 × 14 -> 0대 배정, 70대 미배정
        List<TaskNode> fourteenCollects = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            fourteenCollects.add(TaskNode.of("n" + i, "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 1, false));
        }
        var fullTruck = solver.solve(
                new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(15, 0)), fourteenCollects));
        assertThat(fullTruck.status()).isEqualTo(SolveStatus.OK);
        assertThat(fullTruck.routes().getFirst().selectedNodes()).isEmpty();
        assertThat(fullTruck.unassigned()).hasSize(14);
    }

    @Test
    @DisplayName("T08 5.1·부록 B: 후보 상한(전체 432 / 부분 108)과 차량 출발 가능성 예외(433 / 109), 보호 우선 선별을 검증한다")
    void verifiesCandidateSelectionLimitsAndStartFeasibilityException() {
        var solver = t08Solver();
        List<TaskNode> manyCollects = new ArrayList<>();
        for (int i = 0; i < 450; i++) {
            manyCollects.add(TaskNode.of("n" + i, "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 1, false));
        }

        // 기본 상한: 전체 432, 부분 108
        assertThat(solver.selectCandidates(manyCollects, List.of(truck(0, 0)), SolveMode.FULL))
                .hasSize(432);
        assertThat(solver.selectCandidates(manyCollects, List.of(truck(0, 0)), SolveMode.PARTIAL))
                .hasSize(108);

        // 만차 차량(15대)인데 상한 내 후보가 모두 수거 -> 탈락 목록의 배치 1개 추가(109 / 433)
        List<TaskNode> withDeploy = new ArrayList<>(manyCollects);
        withDeploy.add(TaskNode.of("extra", "0102", DEPOT, TaskWorkType.NORMAL_DEPLOY, 1, 3, false));
        assertThat(solver.selectCandidates(withDeploy, List.of(truck(15, 0)), SolveMode.PARTIAL))
                .hasSize(109);
        assertThat(solver.selectCandidates(withDeploy, List.of(truck(15, 0)), SolveMode.FULL))
                .hasSize(433);

        // 보호 첫 노드(n99)는 최우선 선별
        var pinned = new DriverState("truck-1", DEPOT, 0, 0, 7200, null, false, Set.of(), "n99");
        assertThat(solver.selectCandidates(manyCollects, List.of(pinned), SolveMode.PARTIAL)
                        .getFirst()
                        .nodeId())
                .isEqualTo("n99");

        // 다른 기사에게 잠긴 첫 방문(A)은 다른 기사의 출발 가능 후보로 세지 않고, 상한 밖 일반 수거(B)를 보충한다(PARTIAL 109 / FULL 433)
        var d1 = new DriverState("truck-1", DEPOT, 0, 0, 7200, null, true, Set.of("0102"), "A");
        var d2 = new DriverState("truck-2", DEPOT, 0, 0, 7200, null, false, Set.of(), null);
        var nodeA = TaskNode.of("A", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, true);
        var nodeB = TaskNode.of("B", "0102", new Coordinate(37.502, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false);

        List<TaskNode> partialTasks = new ArrayList<>();
        partialTasks.add(nodeA);
        for (int i = 0; i < 107; i++) {
            partialTasks.add(TaskNode.of("ud-p-" + i, "0200", STATION_A, TaskWorkType.NORMAL_DEPLOY, 5, 1, false));
        }
        partialTasks.add(nodeB);
        var partialLocked = solver.solve(
                new RouteSolveRequest("001", DEPOT, NOW, SolveMode.PARTIAL, List.of(d1, d2), partialTasks));
        assertThat(partialLocked.status()).isEqualTo(SolveStatus.OK);
        assertThat(partialLocked.candidateCount()).isEqualTo(109);
        assertThat(partialLocked.routes().get(0).selectedNodes().getFirst().nodeId())
                .isEqualTo("A");
        assertThat(partialLocked.routes().get(1).selectedNodes().getFirst().nodeId())
                .isEqualTo("B");

        List<TaskNode> fullTasks = new ArrayList<>();
        fullTasks.add(nodeA);
        for (int i = 0; i < 431; i++) {
            fullTasks.add(TaskNode.of("ud-f-" + i, "0200", STATION_A, TaskWorkType.NORMAL_DEPLOY, 5, 1, false));
        }
        fullTasks.add(nodeB);
        var fullLocked =
                solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(d1, d2), fullTasks));
        assertThat(fullLocked.status()).isEqualTo(SolveStatus.OK);
        assertThat(fullLocked.candidateCount()).isEqualTo(433);
        assertThat(fullLocked.routes().get(0).selectedNodes().getFirst().nodeId())
                .isEqualTo("A");
        assertThat(fullLocked.routes().get(1).selectedNodes().getFirst().nodeId())
                .isEqualTo("B");
    }

    @Test
    @DisplayName("T08 5.2·부록 B: 복귀 시한 353초 불가·354초 허용, 부분 갱신 최대 3노드 제한, 벌점(500,500), 건너뛰기, 혼합 적재를 검증한다")
    void verifiesT08SmokeConstraintsAndBoundaries() {
        var solver = t08Solver();
        var pair = List.of(collect("a", 5, false), collect("b", 5, false));

        // 353초: 왕복 27 + 작업 300 + 27 = 354초보다 1초 부족 -> 배정 0건
        var shortShift = new DriverState("t1", DEPOT, 0, 0, 353, null, false, Set.of(), null);
        assertThat(solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(shortShift), pair))
                        .routes()
                        .getFirst()
                        .selectedNodes())
                .isEmpty();

        // 354초: 정확히 일치 -> 1건 배정 허용
        var exactShift = new DriverState("t1", DEPOT, 0, 0, 354, null, false, Set.of(), null);
        assertThat(solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(exactShift), pair))
                        .routes()
                        .getFirst()
                        .selectedNodes())
                .hasSize(1);

        // 부분 갱신(PARTIAL)은 차량당 최대 3개 분할 노드, 전체(FULL)는 4개 모두 가능
        var four =
                List.of(collect("a", 1, false), collect("b", 1, false), collect("c", 1, false), collect("d", 1, false));
        assertThat(solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.PARTIAL, List.of(truck(0, 0)), four))
                        .routes()
                        .getFirst()
                        .selectedNodes())
                .hasSize(3);
        assertThat(solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), four))
                        .routes()
                        .getFirst()
                        .selectedNodes())
                .hasSize(4);

        // 건너뛰기 쿨다운(banned)
        var banned = new DriverState("t1", DEPOT, 0, 0, 7200, null, false, Set.of("0101"), null);
        var bannedResult =
                solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(banned), pair));
        assertThat(bannedResult.routes().getFirst().selectedNodes()).isEmpty();
        assertThat(bannedResult.unassigned()).allMatch(u -> u.reason() == UnassignedReason.COOLDOWN);

        // 혼합 적재: 빈 트럭은 고장 회수 2대만 수행하고 정상 배치 1대는 불가
        var mixed = List.of(
                TaskNode.of("x", "0101", STATION_A, TaskWorkType.BROKEN_RECOVER, 2, 2, false),
                urgentDeploy("y", 1, false));
        var mixedResult =
                solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), mixed));
        var mixedNodes = mixedResult.routes().getFirst().selectedNodes();
        assertThat(mixedNodes).hasSize(1);
        assertThat(mixedNodes.getFirst().workType()).isEqualTo(TaskWorkType.BROKEN_RECOVER);

        // 고장 5대만 실은 트럭은 정상 배치 불가
        var brokenOnly = solver.solve(new RouteSolveRequest(
                "001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 5)), List.of(urgentDeploy("d", 1, false))));
        assertThat(brokenOnly.routes().getFirst().selectedNodes()).isEmpty();

        // 기존 재탐색 일반 수거 5대 벌점 = 100,000 * 5 + 500 = 500,500
        assertThat(solver.penaltyFor(collect("old", 5, true))).isEqualTo(500_500L);

        // 기사 0명 -> NO_VEHICLE, 작업 0건 -> IDLE
        assertThat(solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(), pair))
                        .status())
                .isEqualTo(SolveStatus.NO_VEHICLE);
        assertThat(solver.solve(new RouteSolveRequest(
                                "001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), List.of()))
                        .status())
                .isEqualTo(SolveStatus.IDLE);

        // 없는 lockedNodeId -> 예외
        var badLock = new DriverState("t1", DEPOT, 0, 0, 7200, null, false, Set.of(), "missing");
        assertThatThrownBy(() ->
                        solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(badLock), pair)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 4, D-FOP-27, D-FOP-37: 연속 동일 대여소 묶음, 예정 출발 시각 ETA, 선택적 중간 센터 하차 옵션을 검증한다")
    void verifiesVisitMergingEtaAndOptionalIntermediateCenterUnload() {
        var solver = t08Solver();
        OffsetDateTime scheduled = NOW.plusMinutes(20);
        var beforeDeparture = new DriverState("d1", DEPOT, 0, 0, 7200, scheduled, false, Set.of(), null);
        var pair = List.of(collect("a", 5, false), collect("b", 5, false));

        var merged =
                solver.solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(beforeDeparture), pair));
        assertThat(merged.status()).isEqualTo(SolveStatus.OK);
        DriverRoute r1 = merged.routes().getFirst();
        assertThat(r1.selectedNodes()).hasSize(2);
        // 연속된 같은 대여소 2개 노드는 1개 방문(10대)으로 묶이고, ETA는 예정 출발 시각 + 27초
        assertThat(r1.visits()).hasSize(1);
        assertThat(r1.visits().getFirst().etaAt()).isEqualTo(scheduled.plusSeconds(27));
        assertThat(r1.visits().getFirst().tasks().stream()
                        .mapToInt(PlannedTask::quantity)
                        .sum())
                .isEqualTo(10);

        // 두 서로 다른 대여소 연속 방문 시 앞 방문지 상하차 시간(5대 = 300초)이 다음 ETA에 누적
        var s2 = new TaskNode("b", "0102", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false, 300);
        var twoStations = solver.solve(new RouteSolveRequest(
                "001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), List.of(collect("a", 5, false), s2)));
        List<PlannedVisit> twoVisits = twoStations.routes().getFirst().visits();
        assertThat(twoVisits).hasSize(2);
        assertThat(Duration.between(twoVisits.get(0).etaAt(), twoVisits.get(1).etaAt())
                        .toSeconds())
                .isEqualTo(300L);

        // 운영 기본 설정(enableIntermediateCenterUnload=true)에서 고장 15대 적재 기사도 센터 하차 후 수거 2곳 방문(D-FOP-03)
        var opsSolver = opsSolver();
        var fullBroken = new DriverState("d-broken", STATION_A, 0, 15, 7200, null, false, Set.of(), null);
        var c1 = TaskNode.of("c1", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false);
        var c2 = TaskNode.of("c2", "0102", new Coordinate(37.502, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false);

        var unloadResult = opsSolver.solve(
                new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(fullBroken), List.of(c1, c2)));
        assertThat(unloadResult.status()).isEqualTo(SolveStatus.OK);
        List<PlannedVisit> unloadVisits = unloadResult.routes().getFirst().visits();
        assertThat(unloadVisits).hasSize(3);
        assertThat(unloadVisits.get(0).placeType()).isEqualTo(PlaceType.CENTER);
        assertThat(unloadVisits.get(0).tasks().getFirst().workType()).isEqualTo(TaskWorkType.CENTER_UNLOAD);
        assertThat(unloadVisits.get(0).tasks().getFirst().quantity()).isEqualTo(15);

        // 왕복 거리·이동시간에 센터 복귀 구간 포함(DEPOT -> STATION_A 145m + STATION_A -> DEPOT 145m = 290m, 27 + 27 = 54초)
        assertThat(r1.totalDistanceMeters()).isEqualTo(290L);
        assertThat(r1.totalTravelSeconds()).isEqualTo(54L);
    }

    @Test
    @DisplayName("T08 1.2·6절: Spring 설정 기본값 바인딩, 잘못된 전략/좌표 검증, 잠금-쿨다운 충돌 NO_SOLUTION과 중복 driverId/nodeId 예외를 검증한다")
    void verifiesConfigBindingValidationAndFailureStatuses() {
        // 빈 설정으로 Spring Binder 바인딩 시 운영 기본값(T08 v1.1 + D-FOP-03 중간 하차 활성)이 유지됨
        RouteSolverProperties bound = new Binder(new MapConfigurationPropertySource(Map.of()))
                .bindOrCreate("moduta.field-ops.solver", RouteSolverProperties.class);
        assertThat(bound).isEqualTo(RouteSolverProperties.defaults());
        assertThat(bound.solutionLimit()).isEqualTo(5L);
        assertThat(bound.previousNodeBonusPenalty()).isEqualTo(500L);
        assertThat(bound.legsSpanCostCoefficient()).isEqualTo(100L);
        assertThat(bound.enableIntermediateCenterUnload()).isTrue();

        // 잘못된 전략명 또는 비양수 설정은 기동 시 즉시 실패
        assertThatThrownBy(() -> new RouteSolverProperties(
                        "bad",
                        "UNKNOWN_STRATEGY",
                        "GREEDY_DESCENT",
                        432,
                        108,
                        3,
                        100L,
                        100L,
                        5L,
                        1.3,
                        20.0,
                        60L,
                        7200L,
                        10_000_000L,
                        1_000_000L,
                        100_000L,
                        500L,
                        100L,
                        true))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RouteSolverProperties(
                        "bad",
                        "PARALLEL_CHEAPEST_INSERTION",
                        "GREEDY_DESCENT",
                        0,
                        108,
                        3,
                        100L,
                        100L,
                        5L,
                        1.3,
                        20.0,
                        60L,
                        7200L,
                        10_000_000L,
                        1_000_000L,
                        100_000L,
                        500L,
                        100L,
                        true))
                .isInstanceOf(IllegalArgumentException.class);

        // 비유한·범위 밖 좌표 방어
        assertThatThrownBy(() -> new Coordinate(Double.NaN, 127.0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinate(91.0, 127.0)).isInstanceOf(IllegalArgumentException.class);

        var solver = t08Solver();
        // 잠금 노드와 건너뛰기 쿨다운 충돌 -> NO_SOLUTION + NO_SOLUTION 사유
        var conflictDriver = new DriverState("t1", DEPOT, 0, 0, 7200, null, true, Set.of("0101"), "a");
        var conflict = solver.solve(new RouteSolveRequest(
                "001", DEPOT, NOW, SolveMode.FULL, List.of(conflictDriver), List.of(collect("a", 5, true))));
        assertThat(conflict.status()).isEqualTo(SolveStatus.NO_SOLUTION);
        assertThat(conflict.unassigned()).allMatch(u -> u.reason() == UnassignedReason.NO_SOLUTION);

        // 중복 driverId 입력 -> 예외
        assertThatThrownBy(() -> new RouteSolveRequest(
                        "001",
                        DEPOT,
                        NOW,
                        SolveMode.FULL,
                        List.of(truck(10, 0), truck(10, 0)),
                        List.of(collect("a", 5, false), collect("b", 5, false))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate driverId");

        // 중복 nodeId가 후보 상한(108) 안팎으로 나뉘어도 전체 입력 단계에서 즉시 예외
        List<TaskNode> splitDup = new ArrayList<>();
        splitDup.add(TaskNode.of("dup", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 1, false));
        for (int i = 0; i < 107; i++) {
            splitDup.add(TaskNode.of("mid-" + i, "0102", STATION_A, TaskWorkType.BROKEN_RECOVER, 1, 2, false));
        }
        splitDup.add(TaskNode.of("dup", "0103", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false));
        assertThatThrownBy(() ->
                        new RouteSolveRequest("001", DEPOT, NOW, SolveMode.PARTIAL, List.of(truck(0, 0)), splitDup))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("duplicate nodeId");
    }

    @Test
    @DisplayName("F-FOP-09, D-FOP-33: serviceSecondsPerBike 설정 반영, 전략·해 개수 설정 전환, S1~S4 배차 시나리오를 검증한다")
    void verifiesServiceSecondsConfigAlgorithmSwitchingAndS1ToS4Scenarios() {
        // serviceSecondsPerBike 60초 vs 120초 설정 변경 시 다음 방문지 ETA가 정확히 300초 차이
        RouteSolverProperties d = RouteSolverProperties.defaults();
        var slowServiceSolver = new OrToolsRouteSolver(new RouteSolverProperties(
                "slow-service",
                d.firstSolutionStrategy(),
                d.localSearchMetaheuristic(),
                d.fullCandidateLimit(),
                d.partialCandidateLimit(),
                d.partialHeadSize(),
                d.fullSearchTimeLimitMs(),
                d.partialSearchTimeLimitMs(),
                d.solutionLimit(),
                d.roadDetourFactor(),
                d.truckSpeedKmh(),
                120L,
                d.maxHorizonSeconds(),
                d.urgentPenaltyPerBike(),
                d.brokenPenaltyPerBike(),
                d.normalPenaltyPerBike(),
                d.previousNodeBonusPenalty(),
                d.legsSpanCostCoefficient(),
                true));
        var twoTasks = List.of(
                TaskNode.of("t1", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("t2", "0102", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false));
        var fastVisits = opsSolver()
                .solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), twoTasks))
                .routes()
                .getFirst()
                .visits();
        var slowVisits = slowServiceSolver
                .solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(0, 0)), twoTasks))
                .routes()
                .getFirst()
                .visits();
        assertThat(Duration.between(fastVisits.get(0).etaAt(), fastVisits.get(1).etaAt())
                        .toSeconds())
                .isEqualTo(300L);
        assertThat(Duration.between(slowVisits.get(0).etaAt(), slowVisits.get(1).etaAt())
                        .toSeconds())
                .isEqualTo(600L);

        // 전략 전환(PATH_CHEAPEST_ARC + GUIDED_LOCAL_SEARCH + solutionLimit=0 무제한) 동작 확인
        var glsSolver = new OrToolsRouteSolver(new RouteSolverProperties(
                "gls-switch",
                "PATH_CHEAPEST_ARC",
                "GUIDED_LOCAL_SEARCH",
                d.fullCandidateLimit(),
                d.partialCandidateLimit(),
                d.partialHeadSize(),
                300L,
                200L,
                0L,
                d.roadDetourFactor(),
                d.truckSpeedKmh(),
                d.serviceSecondsPerBike(),
                d.maxHorizonSeconds(),
                d.urgentPenaltyPerBike(),
                d.brokenPenaltyPerBike(),
                d.normalPenaltyPerBike(),
                d.previousNodeBonusPenalty(),
                d.legsSpanCostCoefficient(),
                true));
        var glsResult = glsSolver.solve(
                new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, List.of(truck(5, 0)), twoTasks));
        assertThat(glsResult.status()).isEqualTo(SolveStatus.OK);
        assertThat(glsResult.routes().getFirst().selectedNodes()).hasSize(2);

        // S1(수거→배치 연쇄): 빈 트럭이 수거 5대 후 긴급 배치 5대를 연쇄 수행
        var s1 = opsSolver()
                .solve(new RouteSolveRequest(
                        "001",
                        DEPOT,
                        NOW,
                        SolveMode.FULL,
                        List.of(truck(0, 0)),
                        List.of(
                                TaskNode.of("s1-c", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                                TaskNode.of(
                                        "s1-d",
                                        "0102",
                                        new Coordinate(37.502, 127.0),
                                        TaskWorkType.NORMAL_DEPLOY,
                                        5,
                                        1,
                                        false))));
        assertThat(s1.routes().getFirst().selectedNodes())
                .extracting(TaskNode::nodeId)
                .containsExactly("s1-c", "s1-d");

        // S2(긴급 우선): 1건만 수행 가능한 잔여 시간일 때 일반 수거보다 긴급 배치를 우선 선택
        var s2Driver = new DriverState("t1", DEPOT, 5, 0, 400, null, false, Set.of(), null);
        var s2 = opsSolver()
                .solve(new RouteSolveRequest(
                        "001",
                        DEPOT,
                        NOW,
                        SolveMode.FULL,
                        List.of(s2Driver),
                        List.of(
                                TaskNode.of("s2-normal", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                                TaskNode.of("s2-urgent", "0102", STATION_A, TaskWorkType.NORMAL_DEPLOY, 5, 1, false))));
        assertThat(s2.routes().getFirst().selectedNodes())
                .extracting(TaskNode::nodeId)
                .containsExactly("s2-urgent");

        // S3(고장 회수 + 중간 센터 하차): 고장 12대 적재 기사가 센터 하차 후 정상 수거 5대 수행
        var s3Driver = new DriverState("t1", STATION_A, 0, 12, 7200, null, false, Set.of(), null);
        var s3 = opsSolver()
                .solve(new RouteSolveRequest(
                        "001",
                        DEPOT,
                        NOW,
                        SolveMode.FULL,
                        List.of(s3Driver),
                        List.of(TaskNode.of("s3-c", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false))));
        assertThat(s3.routes().getFirst().visits())
                .extracting(PlannedVisit::placeType)
                .containsExactly(PlaceType.CENTER, PlaceType.STATION);

        // S4(다중 기사 분산): 북쪽 2곳·남쪽 2곳 작업을 기사 2명에게 2건씩 균형 분산 배정
        var s4Drivers = List.of(
                new DriverState("d1", DEPOT, 0, 0, 7200, null, false, Set.of(), null),
                new DriverState("d2", DEPOT, 0, 0, 7200, null, false, Set.of(), null));
        var s4Tasks = List.of(
                TaskNode.of("n1", "0101", new Coordinate(37.501, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("n2", "0102", new Coordinate(37.502, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("n3", "0103", new Coordinate(37.499, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("n4", "0104", new Coordinate(37.498, 127.0), TaskWorkType.NORMAL_COLLECT, 5, 3, false));
        var s4 = opsSolver().solve(new RouteSolveRequest("001", DEPOT, NOW, SolveMode.FULL, s4Drivers, s4Tasks));
        assertThat(s4.status()).isEqualTo(SolveStatus.OK);
        assertThat(s4.routes().stream().mapToInt(r -> r.selectedNodes().size()).sum())
                .isEqualTo(4);
        assertThat(s4.routes()).allSatisfy(r -> assertThat(r.selectedNodes()).hasSize(2));
    }

    @Test
    @DisplayName("F-FOP-09 명세 배차 예시(S1~S4): 기사 2명(정상4·고장7 / 빈 트럭)이 S1(+13 분할)·S2(0대 긴급 -4)·S3(-5)·S4(고장2)를 분담한다")
    void verifiesSpecDispatchExampleS1ToS4WithTwoDrivers() {
        // A센터(37.5, 127.0): 기사1(정상 4·고장 7, S2 인근), 기사2(빈 트럭 0, S1 인근)
        var s2Loc = new Coordinate(37.501, 127.0); // A센터 바로 옆 S2(0대 완전 고갈 -4대, 1순위)
        var s1Loc = new Coordinate(37.495, 127.0); // S1(+13대 -> [5,5,3], 3순위)
        var s3Loc = new Coordinate(37.493, 127.0); // S3(-5대 부족, 3순위)
        var s4Loc = new Coordinate(37.491, 127.0); // S4(고장 2대 회수, 2순위)

        var driver1 = new DriverState("driver-1", DEPOT, 4, 7, 7200, null, false, Set.of(), null);
        var driver2 = new DriverState("driver-2", s1Loc, 0, 0, 7200, null, false, Set.of(), null);

        var tasks = List.of(
                TaskNode.of("s1-1", "S1", s1Loc, TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("s1-2", "S1", s1Loc, TaskWorkType.NORMAL_COLLECT, 5, 3, false),
                TaskNode.of("s1-3", "S1", s1Loc, TaskWorkType.NORMAL_COLLECT, 3, 3, false),
                TaskNode.of("s2-1", "S2", s2Loc, TaskWorkType.NORMAL_DEPLOY, 4, 1, false),
                TaskNode.of("s3-1", "S3", s3Loc, TaskWorkType.NORMAL_DEPLOY, 5, 3, false),
                TaskNode.of("s4-1", "S4", s4Loc, TaskWorkType.BROKEN_RECOVER, 2, 2, false));

        var result = opsSolver()
                .solve(new RouteSolveRequest("A", DEPOT, NOW, SolveMode.FULL, List.of(driver1, driver2), tasks));
        assertThat(result.status()).isEqualTo(SolveStatus.OK);
        assertThat(result.unassigned()).isEmpty();

        DriverRoute r1 = result.routes().get(0);
        DriverRoute r2 = result.routes().get(1);
        // 기사1은 정상 4대를 실고 있어 바로 옆 S2(1순위 긴급 배치 4대)를 최우선 해소
        assertThat(r1.selectedNodes()).extracting(TaskNode::stationId).contains("S2");
        assertThat(r1.selectedNodes().getFirst().stationId()).isEqualTo("S2");
        // 기사2는 S1(5+5+3=13대)을 1개 방문지로 묶어 수거하고 S3·S4를 처리
        assertThat(
                        r2.visits().stream()
                                .filter(v -> "S1".equals(v.stationId()))
                                .findFirst()
                                .orElseThrow()
                                .tasks()
                                .stream()
                                .mapToInt(PlannedTask::quantity)
                                .sum())
                .isEqualTo(13);
        assertThat(r2.selectedNodes()).extracting(TaskNode::stationId).contains("S1", "S3", "S4");
    }
}
