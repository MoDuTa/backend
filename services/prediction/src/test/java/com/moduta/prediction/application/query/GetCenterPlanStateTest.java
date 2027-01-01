package com.moduta.prediction.application.query;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.failed;
import static com.moduta.prediction.RefreshScenario.held;
import static com.moduta.prediction.RefreshScenario.heldTarget;
import static com.moduta.prediction.RefreshScenario.plan;
import static com.moduta.prediction.RefreshScenario.planId;
import static com.moduta.prediction.RefreshScenario.reply;
import static com.moduta.prediction.RefreshScenario.target;
import static com.moduta.prediction.RefreshScenario.trucksOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.query.dto.GetCenterPlanStateResult;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.TargetSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PRD-06 계획 최신 상태 제공. 08:00 회차에 전체 계획을 받는다. */
@PredictionTest
class GetCenterPlanStateTest {

    private static final String PLAN = planId(at("08:00"), "C1");

    @Autowired
    RefreshScenario scenario;

    @Autowired
    GetCenterPlanState getCenterPlanState;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    /** 대여소마다 {@code 번호 최소/적정/최대 방향 목표} */
    private static List<String> stationsOf(GetCenterPlanStateResult result) {
        return result.stations().stream()
                .map(station -> "%s %d/%d/%d %s %s"
                        .formatted(
                                station.stationId(),
                                station.standard().minStock(),
                                station.standard().optimalStock(),
                                station.standard().maxStock(),
                                station.direction(),
                                station.truckTargetStock()))
                .toList();
    }

    private long lastTruckPolicySeq() {
        return jdbc.sql("SELECT last_policy_seq FROM prediction_api_state WHERE api_type = 'TRUCK'")
                .query(Long.class)
                .single();
    }

    @Test
    @DisplayName("F-PRD-06 1단계 계획을 받은 뒤 트럭 목표를 받기 전에는 계획의 초기 목표와 그 유효 구간을 준다")
    void answersInitialTargets() {
        scenario.trucks = request -> trucksOf(request, (sent, row) -> {
            String planId = planId(sent.input().baseAt(), row.centerId());
            var standard = plan(planId, sent.input().baseAt(), 5, 10, 18);
            return switch (row.stationId()) {
                case S1 -> target(S1, planId, "NONE", null, standard);
                case S2 -> heldTarget(S2, standard);
                default -> target(S3, planId, "DELIVERY", 9, standard);
            };
        });
        scenario.refresh("08:00");

        GetCenterPlanStateResult result = getCenterPlanState.execute("C1");
        assertThat(result.refreshStatus()).isEqualTo(RefreshStatus.FRESH);
        CenterPlan plan = result.plan();
        assertThat(plan.planId()).isEqualTo(PLAN);
        assertThat(plan.validFrom()).isEqualTo(at("08:00"));
        assertThat(plan.validUntil()).isEqualTo(at("10:00"));
        assertThat(plan.lastPolicySeq()).isEqualTo(lastTruckPolicySeq());
        assertThat(plan.lastBaseAt()).isEqualTo(at("08:00"));
        assertThat(plan.targetSource()).isEqualTo(TargetSource.PLAN);
        assertThat(plan.targetValidFrom()).isEqualTo(at("08:00"));
        assertThat(plan.targetValidUntil()).isEqualTo(at("08:10"));
        assertThat(stationsOf(result)).containsExactly(S1 + " 5/10/18 NONE null", S2 + " 5/10/18 null null");
    }

    @Test
    @DisplayName("F-PRD-06 1단계 가장 최근 트럭 목표를 주고, 이번에 보류된 대여소는 초기 목표가 아니라 null이다")
    void answersLatestTargets() {
        scenario.refresh("08:00");
        scenario.trucks = request -> reply(
                target(S1, PLAN, "PICKUP", 4, null),
                held(S2, "OPERATIONS_UNAVAILABLE"),
                target(S3, planId(at("08:00"), "C2"), "DELIVERY", 9, null));
        scenario.refresh("08:10");

        GetCenterPlanStateResult result = getCenterPlanState.execute("C1");
        CenterPlan plan = result.plan();
        assertThat(plan.targetSource()).isEqualTo(TargetSource.TARGET);
        assertThat(plan.targetValidFrom()).isEqualTo(at("08:10"));
        assertThat(plan.targetValidUntil()).isEqualTo(at("08:20"));
        assertThat(plan.lastPolicySeq()).isEqualTo(lastTruckPolicySeq());
        assertThat(plan.lastBaseAt()).isEqualTo(at("08:10"));
        assertThat(stationsOf(result)).containsExactly(S1 + " 5/10/18 COLLECT 4", S2 + " 5/10/18 null null");
    }

    @Test
    @DisplayName("R-PRD-06 이번 회차에 목표를 하나도 저장하지 못했으면 앞 회차의 목표를 끝난 유효 구간과 함께 준다")
    void keepsExpiredTargets() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        scenario.trucks = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:20");

        GetCenterPlanStateResult result = getCenterPlanState.execute("C1");
        assertThat(result.refreshStatus()).isEqualTo(RefreshStatus.DELAYED);
        assertThat(result.plan().planId()).isEqualTo(PLAN);
        assertThat(result.plan().targetValidUntil()).isEqualTo(at("08:20"));
        assertThat(result.plan().lastBaseAt()).isEqualTo(at("08:10"));
        assertThat(stationsOf(result)).containsExactly(S1 + " 5/10/18 DEPLOY 9", S2 + " 5/10/18 DEPLOY 9");
    }

    @Test
    @DisplayName("F-PRD-06 2단계 적용 구간이 끝났으면 '계획 없음'이다. 포화도에 이어 쓰는 직전 재고 기준도 주지 않는다")
    void answersNoPlanAfterPeriod() {
        scenario.refresh("08:00");
        clock.moveTo(at("09:59:59").toZonedDateTime());
        assertThat(getCenterPlanState.execute("C1").plan()).isNotNull();

        AtomicReference<GetCenterPlanStateResult> waiting = new AtomicReference<>();
        scenario.trucks = request -> {
            scenario.passUntil(at("10:00"));
            waiting.set(getCenterPlanState.execute("C1"));
            return failed(CallReason.API_TIMEOUT);
        };
        scenario.refresh("10:00");

        assertThat(waiting).hasValue(new GetCenterPlanStateResult("C1", RefreshStatus.FRESH, null, List.of()));
        assertThat(getCenterPlanState.execute("C1").refreshStatus()).isEqualTo(RefreshStatus.STOPPED);
    }

    @Test
    @DisplayName("D-PRD-31 계획을 받은 적이 없는 센터와 직전 전체 계획에서 계획을 받지 못한 센터는 거절하지 않고 '계획 없음'이다")
    void answersNoPlanForUnknownCenter() {
        assertThat(getCenterPlanState.execute("C1"))
                .isEqualTo(new GetCenterPlanStateResult("C1", null, null, List.of()));

        scenario.refresh("08:00");
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> row.centerId().equals("C2")
                        ? held(row.stationId(), "RANGE_UNAVAILABLE")
                        : RefreshScenario.truck(sent, row));
        scenario.refresh("10:00");

        assertThat(getCenterPlanState.execute("C1").plan()).isNotNull();
        assertThat(getCenterPlanState.execute("C2").plan()).isNull();
        assertThat(getCenterPlanState.execute("C9"))
                .isEqualTo(new GetCenterPlanStateResult("C9", RefreshStatus.FRESH, null, List.of()));
    }
}
