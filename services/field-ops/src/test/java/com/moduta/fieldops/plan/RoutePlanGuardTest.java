package com.moduta.fieldops.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.fieldops.application.plan.RoutePlanGuard;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ExclusionReason;
import com.moduta.fieldops.application.plan.RoutePlanGuard.RoutingParameters;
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
import com.moduta.fieldops.infra.solver.OrToolsRouteSolver;
import com.moduta.fieldops.infra.solver.RouteSolverProperties;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** F-FOP-09, T08 3.2·6·7.1절: 기사 사전 필터링, 꼬리 재검증, 비연속 A→B→A 차단, 미배정 사유 매핑 단위 테스트. */
class RoutePlanGuardTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final OffsetDateTime NOW = OffsetDateTime.of(2025, 7, 11, 8, 0, 0, 0, KST);
    private static final Coordinate CENTER = new Coordinate(37.5, 127.0);
    private static final Coordinate STATION_A = new Coordinate(37.501, 127.0);
    private static final Coordinate STATION_B = new Coordinate(37.502, 127.0);
    private static final Coordinate FAR_1KM = new Coordinate(37.509, 127.0);
    private static final RoutingParameters PARAMS = RoutingParameters.t08Defaults();

    @Test
    @DisplayName("T08 3.2절: 보호 목적지 수행 불가 또는 센터 복귀 시간 부족 기사를 사전 제외해 정상 기사 배차를 보장한다")
    void filtersInfeasibleDriversBeforeSolving() {
        var healthy = new DriverState("d1", CENTER, 0, 0, 7200, null, false, Set.of(), null);
        // 적재 12대에 보호 수거 5대 -> 17대(적재 초과)
        var overloadedLocked = new DriverState("d2", STATION_A, 12, 0, 7200, null, true, Set.of(), "lock-a");
        // 약 1km 거리(보정 1301m, 이동 235초)인데 남은 근무 200초 -> 센터 복귀 불가
        var shortShift = new DriverState("d3", FAR_1KM, 0, 0, 200, null, true, Set.of(), null);

        var lockA = TaskNode.of("lock-a", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, true);
        var normalB = TaskNode.of("b1", "0102", STATION_B, TaskWorkType.NORMAL_COLLECT, 5, 3, false);

        var filtered = RoutePlanGuard.filterFeasibleDrivers(
                List.of(healthy, overloadedLocked, shortShift), List.of(lockA, normalB), CENTER, PARAMS);

        assertThat(filtered.feasibleDrivers()).extracting(DriverState::driverId).containsExactly("d1");
        assertThat(filtered.excludedDrivers()).hasSize(2);
        assertThat(filtered.excludedDrivers())
                .extracting(e -> e.driver().driverId(), RoutePlanGuard.ExcludedDriver::reason)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("d2", ExclusionReason.LOCKED_NODE_INFEASIBLE),
                        org.assertj.core.groups.Tuple.tuple("d3", ExclusionReason.INSUFFICIENT_RETURN_TIME));

        // 사전 필터링 후 정상 기사(d1)만으로 계산하면 NO_SOLUTION 없이 정상 배정
        var solver = new OrToolsRouteSolver(RouteSolverProperties.defaults());
        var result = solver.solve(new RouteSolveRequest(
                "001", CENTER, NOW, SolveMode.FULL, filtered.feasibleDrivers(), List.of(normalB)));
        assertThat(result.status()).isEqualTo(SolveStatus.OK);
        assertThat(result.routes().getFirst().selectedNodes())
                .extracting(TaskNode::nodeId)
                .containsExactly("b1");
    }

    @Test
    @DisplayName("T08 6·7.1절: 부분 갱신 꼬리(tail) 적재/복귀 시한 위반 절단과 비연속 A→B→A 재방문 차단을 검증한다")
    void validatesTailLoadTimeAndBlocksNonConsecutiveRevisit() {
        var driver = new DriverState("d1", CENTER, 10, 0, 7200, null, false, Set.of(), null);
        var a1 = TaskNode.of("a1", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 3, 3, false);
        var a2 = TaskNode.of("a2", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 2, 3, false);
        var b1 = TaskNode.of("b1", "0102", STATION_B, TaskWorkType.NORMAL_DEPLOY, 5, 3, false);
        var aRevisit = TaskNode.of("a3", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 5, 3, false);

        // head: A(3+2 연속 묶음) -> B(5 배치), tail: A(비연속 재방문)
        var headRoute = new DriverRoute(
                "d1",
                List.of(a1, a2, b1),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW.plusSeconds(27),
                                List.of(
                                        new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3),
                                        new PlannedTask("a2", TaskWorkType.NORMAL_COLLECT, 2, 3))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(354),
                                List.of(new PlannedTask("b1", TaskWorkType.NORMAL_DEPLOY, 5, 3)))),
                0L,
                0L);

        var validated = RoutePlanGuard.validateAndMergeRoutes(
                List.of(driver),
                List.of(headRoute),
                Map.of("d1", List.of(aRevisit)),
                Map.of(),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);

        var visits = validated.routes().getFirst().visits();
        assertThat(visits).hasSize(2);
        // 연속 A(3+2)는 1개 방문·1개 작업(5대)으로 집계
        assertThat(visits.get(0).stationId()).isEqualTo("0101");
        assertThat(visits.get(0).tasks()).hasSize(1);
        assertThat(visits.get(0).tasks().getFirst().quantity()).isEqualTo(5);
        assertThat(visits.get(1).stationId()).isEqualTo("0102");
        // 비연속 두 번째 A는 차단되어 미배정으로 전환
        assertThat(validated.droppedTasks()).hasSize(1);
        assertThat(validated.droppedTasks().getFirst().nodeId()).isEqualTo("a3");
        assertThat(validated.droppedTasks().getFirst().erdReason()).isEqualTo("CAPACITY");

        // 꼬리 복귀 시한 위반: 남은 시간 400초에서 A(354초) 후 B 꼬리 추가 시 TIME_LIMIT으로 절단
        var tightDriver = new DriverState("d1", CENTER, 0, 0, 400, null, false, Set.of(), null);
        var headA = new DriverRoute(
                "d1",
                List.of(a1),
                List.of(new PlannedVisit(
                        PlaceType.STATION,
                        "0101",
                        NOW.plusSeconds(27),
                        List.of(new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3)))),
                0L,
                0L);
        var tailB = TaskNode.of("tb", "0102", STATION_B, TaskWorkType.NORMAL_COLLECT, 5, 3, false);
        var timeValidated = RoutePlanGuard.validateAndMergeRoutes(
                List.of(tightDriver),
                List.of(headA),
                Map.of("d1", List.of(tailB)),
                Map.of(),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(timeValidated.routes().getFirst().visits()).hasSize(1);
        assertThat(timeValidated.droppedTasks()).hasSize(1);
        assertThat(timeValidated.droppedTasks().getFirst().erdReason()).isEqualTo("TIME_LIMIT");

        // 꼬리(tail)에 건너뛰기 쿨다운 대여소가 남아 있으면 COOLDOWN으로 절단
        var cooldownDriver = new DriverState("d1", CENTER, 0, 0, 7200, null, false, Set.of("0102"), null);
        var cooldownValidated = RoutePlanGuard.validateAndMergeRoutes(
                List.of(cooldownDriver),
                List.of(headA),
                Map.of("d1", List.of(tailB)),
                Map.of(),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(cooldownValidated.routes().getFirst().visits()).hasSize(1);
        assertThat(cooldownValidated.droppedTasks()).hasSize(1);
        assertThat(cooldownValidated.droppedTasks().getFirst().erdReason()).isEqualTo("COOLDOWN");

        // 진행 중(WORKING) 대여소의 첫 잠금 노드 + 후속 대여소 B는 모두 유지되고, 이탈 후 WORKING 재방문만 차단된다
        var workingDriver = new DriverState("d1", STATION_A, 0, 0, 7200, null, true, Set.of(), "a1");
        var headWorking = new DriverRoute(
                "d1",
                List.of(a1, tailB),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW,
                                List.of(new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(207),
                                List.of(new PlannedTask("tb", TaskWorkType.NORMAL_COLLECT, 5, 3)))),
                0L,
                0L);
        var workingValidated = RoutePlanGuard.validateAndMergeRoutes(
                List.of(workingDriver),
                List.of(headWorking),
                Map.of("d1", List.of(aRevisit)),
                Map.of("d1", "0101"),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(workingValidated.routes().getFirst().visits())
                .extracting(RoutePlanGuard.ValidatedVisit::stationId)
                .containsExactly("0101", "0102");
        assertThat(workingValidated.droppedTasks())
                .extracting(RoutePlanGuard.DroppedTask::nodeId)
                .containsExactly("a3");

        // 진행 중(WORKING) 대여소의 잠금 노드(a1) 뒤에 같은 대여소 신규 노드(a2)가 붙으면 a2부터 차단된다
        var headWorkingWithNew = new DriverRoute(
                "d1",
                List.of(a1, a2, tailB),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW,
                                List.of(
                                        new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3),
                                        new PlannedTask("a2", TaskWorkType.NORMAL_COLLECT, 2, 3))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(327),
                                List.of(new PlannedTask("tb", TaskWorkType.NORMAL_COLLECT, 5, 3)))),
                0L,
                0L);
        var blockedNew = RoutePlanGuard.validateAndMergeRoutes(
                List.of(workingDriver),
                List.of(headWorkingWithNew),
                Map.of(),
                Map.of("d1", "0101"),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(blockedNew.routes().getFirst().visits())
                .extracting(RoutePlanGuard.ValidatedVisit::stationId)
                .containsExactly("0101", "0102");
        assertThat(blockedNew
                        .routes()
                        .getFirst()
                        .visits()
                        .getFirst()
                        .tasks()
                        .getFirst()
                        .quantity())
                .isEqualTo(3);
        assertThat(blockedNew.droppedTasks())
                .extracting(RoutePlanGuard.DroppedTask::nodeId)
                .containsExactly("a2");

        // 본인 WORKING 방문에 이미 배정된 두 번째 작업(workingNodeIds 포함)은 허용하고, 타 기사의 previous=true 작업은 차단한다
        var ownWorkingBroken = TaskNode.of("w-broken", "0101", STATION_A, TaskWorkType.BROKEN_RECOVER, 1, 2, true);
        var headOwnMulti = new DriverRoute(
                "d1",
                List.of(a1, ownWorkingBroken, tailB),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW,
                                List.of(
                                        new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3),
                                        new PlannedTask("w-broken", TaskWorkType.BROKEN_RECOVER, 1, 2))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(267),
                                List.of(new PlannedTask("tb", TaskWorkType.NORMAL_COLLECT, 5, 3)))),
                0L,
                0L);
        var ownAllowed = RoutePlanGuard.validateAndMergeRoutes(
                List.of(workingDriver),
                List.of(headOwnMulti),
                Map.of(),
                Map.of("d1", "0101"),
                Map.of("d1", Set.of("a1", "w-broken")),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(ownAllowed.routes().getFirst().visits())
                .extracting(RoutePlanGuard.ValidatedVisit::stationId)
                .containsExactly("0101", "0102");
        assertThat(ownAllowed.droppedTasks()).isEmpty();

        var otherDriverPrev = TaskNode.of("other-prev", "0101", STATION_A, TaskWorkType.NORMAL_COLLECT, 2, 3, true);
        var deployB = TaskNode.of("dep-b", "0102", STATION_B, TaskWorkType.NORMAL_DEPLOY, 5, 3, false);
        var d1Carry1 = new DriverState("d1", STATION_A, 1, 0, 7200, null, true, Set.of(), "a1");
        var headOtherPrev = new DriverRoute(
                "d1",
                List.of(a1, otherDriverPrev, deployB),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW,
                                List.of(
                                        new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3),
                                        new PlannedTask("other-prev", TaskWorkType.NORMAL_COLLECT, 2, 3))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(327),
                                List.of(new PlannedTask("dep-b", TaskWorkType.NORMAL_DEPLOY, 5, 3)))),
                0L,
                0L);
        var otherBlocked = RoutePlanGuard.validateAndMergeRoutes(
                List.of(d1Carry1),
                List.of(headOtherPrev),
                Map.of(),
                Map.of("d1", "0101"),
                Map.of("d1", Set.of("a1")),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(otherBlocked.routes().getFirst().visits()).hasSize(1);
        assertThat(otherBlocked.droppedTasks())
                .extracting(RoutePlanGuard.DroppedTask::nodeId)
                .containsExactly("other-prev", "dep-b");

        // 타 기사 노드가 선두 WORKING 본인 작업들 사이에 끼어들어도, 뒤따르는 본인 WORKING 노드는 droppedTasks에 중복 추가되지 않음
        var interleavedOwnAfterOther = new DriverRoute(
                "d1",
                List.of(a1, otherDriverPrev, ownWorkingBroken, deployB),
                List.of(
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0101",
                                NOW,
                                List.of(
                                        new PlannedTask("a1", TaskWorkType.NORMAL_COLLECT, 3, 3),
                                        new PlannedTask("other-prev", TaskWorkType.NORMAL_COLLECT, 2, 3),
                                        new PlannedTask("w-broken", TaskWorkType.BROKEN_RECOVER, 1, 2))),
                        new PlannedVisit(
                                PlaceType.STATION,
                                "0102",
                                NOW.plusSeconds(327),
                                List.of(new PlannedTask("dep-b", TaskWorkType.NORMAL_DEPLOY, 5, 3)))),
                0L,
                0L);
        var ownNotDuplicatedInDrop = RoutePlanGuard.validateAndMergeRoutes(
                List.of(d1Carry1),
                List.of(interleavedOwnAfterOther),
                Map.of(),
                Map.of("d1", "0101"),
                Map.of("d1", Set.of("a1", "w-broken")),
                Map.of(),
                CENTER,
                NOW,
                PARAMS);
        assertThat(ownNotDuplicatedInDrop.droppedTasks())
                .extracting(RoutePlanGuard.DroppedTask::nodeId)
                .containsExactly("other-prev", "dep-b");
    }

    @Test
    @DisplayName("ERD 3.17·API 명세서: 내부 미배정 사유가 허용 코드(NO_DRIVER, CAPACITY, TIME_LIMIT, COOLDOWN)로 매핑된다")
    void mapsInternalUnassignedReasonsToErdCodes() {
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.NO_DRIVER))
                .isEqualTo("NO_DRIVER");
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.COOLDOWN))
                .isEqualTo("COOLDOWN");
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.TIME_LIMIT))
                .isEqualTo("TIME_LIMIT");
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.CANDIDATE_LIMIT))
                .isEqualTo("CAPACITY");
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.NO_SOLUTION))
                .isEqualTo("CAPACITY");
        assertThat(RoutePlanGuard.mapUnassignedReason(UnassignedReason.UNASSIGNED))
                .isEqualTo("CAPACITY");
    }
}
