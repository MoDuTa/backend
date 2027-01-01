package com.moduta.prediction.application.refresh;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.failed;
import static com.moduta.prediction.RefreshScenario.heldTarget;
import static com.moduta.prediction.RefreshScenario.plan;
import static com.moduta.prediction.RefreshScenario.planId;
import static com.moduta.prediction.RefreshScenario.reply;
import static com.moduta.prediction.RefreshScenario.target;
import static com.moduta.prediction.RefreshScenario.trucksOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.event.testing.OutboxEvents.Saved;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.port.ApiReply;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.CenterInput;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.PlanAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** F-PRD-05의 트럭 요청: 전체 계획과 전체 목표를 고르는 규칙과 저장, EV-PRD-02·03 */
@PredictionTest
class RefreshTruckTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    RefreshScenario scenario;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    private RequestType requested(String base) {
        scenario.refresh(base);
        return scenario.input().requestType();
    }

    private List<Saved> events(String type) {
        return OutboxEvents.ofType(jdbc, type);
    }

    private String truckCall(String base) {
        return rows.texts("""
                SELECT status || coalesce(' ' || reason, '') FROM refresh_call WHERE api_type = 'TRUCK' AND base_at = '%s'
                """.formatted(at(base))).getFirst();
    }

    private Map<String, CurrentPlan> sentPlans() {
        return scenario.input().centers().stream()
                .map(CenterInput::currentPlan)
                .filter(Objects::nonNull)
                .collect(Collectors.toMap(CurrentPlan::centerId, sent -> sent));
    }

    private List<String> omissions() {
        return rows.texts("""
                SELECT reason || coalesce(' ' || station_id, '') || coalesce(' ' || center_id, '') FROM refresh_omission
                WHERE api_type = 'TRUCK' ORDER BY 1
                """);
    }

    @Test
    @DisplayName("EV-PRD-02 전체 계획은 센터마다 저장하고 재고 기준과 처음 트럭 목표를 함께 보낸다")
    void savesFullPlan() {
        scenario.trucks = request -> trucksOf(request, (sent, row) -> {
            String planId = planId(sent.input().baseAt(), row.centerId());
            var plan = plan(planId, sent.input().baseAt(), 5, 10, 18);
            return switch (row.stationId()) {
                case S1 -> target(S1, planId, "PICKUP", 4, plan);
                case S2 -> target(S2, planId, "NONE", null, plan);
                default -> heldTarget(S3, plan);
            };
        });
        assertThat(requested("08:00")).isEqualTo(RequestType.FULL_PLAN);

        String planId = planId(at("08:00"), "C1");
        List<Saved> events = events("EV-PRD-02");
        assertThat(events).extracting(Saved::messageKey).containsExactlyInAnyOrder("C1", "C2");
        assertThat(events).allMatch(event -> event.topic().equals("001.prediction.relocation-plan"));
        assertThat(events.stream()
                        .filter(event -> event.messageKey().equals("C1"))
                        .findFirst()
                        .orElseThrow()
                        .payload())
                .isEqualTo(JSON.readTree("""
                        {"tenantId":"001","centerId":"C1","planId":"%s","baseAt":"2026-12-29T08:00:00+09:00",
                         "validFrom":"2026-12-29T08:00:00+09:00","validUntil":"2026-12-29T10:00:00+09:00",
                         "policySeq":1,"initialTargetUntil":"2026-12-29T08:10:00+09:00",
                         "stations":[
                          {"stationId":"001-S1","minStock":5,"optimalStock":10,"maxStock":18,
                           "direction":"COLLECT","truckTargetStock":4},
                          {"stationId":"001-S2","minStock":5,"optimalStock":10,"maxStock":18,
                           "direction":"NONE","truckTargetStock":null}]}
                        """.formatted(planId)));
        assertThat(rows.row("SELECT * FROM refresh_call WHERE api_type = 'TRUCK'"))
                .containsEntry("result_station_count", 2)
                .containsEntry("held_station_count", 1)
                .containsEntry("standard_station_count", 3)
                .containsEntry("plan_station_count", 1);
        assertThat(rows.texts("SELECT DISTINCT is_recovery::text FROM relocation_plan"))
                .containsExactly("false");
        assertThat(rows.texts("SELECT is_full_plan_needed::text FROM prediction_state"))
                .containsExactly("false");
    }

    @Test
    @DisplayName("EV-PRD-03 전체 목표는 유효한 계획의 재고 기준을 담아 요청하고, 센터마다 목표를 보낸다")
    void savesTruckTargets() {
        scenario.refresh("08:00");
        scenario.run("DELETE FROM outbox_event");
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);

        assertThat(sentPlans()).containsOnlyKeys("C1", "C2");
        assertThat(sentPlans().get("C1").planId()).isEqualTo(planId(at("08:00"), "C1"));
        assertThat(sentPlans().get("C1").validUntil()).isEqualTo(at("10:00"));
        assertThat(sentPlans().get("C1").stationIds()).containsExactlyInAnyOrder(S1, S2);
        assertThat(events("EV-PRD-02")).isEmpty();
        Saved event = events("EV-PRD-03").stream()
                .filter(row -> row.messageKey().equals("C2"))
                .findFirst()
                .orElseThrow();
        assertThat(event.topic()).isEqualTo("001.prediction.truck-targets");
        assertThat(event.payload()).isEqualTo(JSON.readTree("""
                {"tenantId":"001","centerId":"C2","planId":"%s","baseAt":"2026-12-29T08:10:00+09:00","policySeq":2,
                 "validFrom":"2026-12-29T08:10:00+09:00","validUntil":"2026-12-29T08:20:00+09:00",
                 "stations":[{"stationId":"001-S3","direction":"DEPLOY","truckTargetStock":9}]}
                """.formatted(planId(at("08:00"), "C2"))));
    }

    @Test
    @DisplayName("R-PRD-05 전체 계획은 한국 시각 짝수 시 정각에 요청하고, 그 사이에는 전체 목표를 요청한다")
    void choosesRequestType() {
        assertThat(requested("08:00")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(requested("09:50")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(requested("10:00")).isEqualTo(RequestType.FULL_PLAN);
    }

    @Test
    @DisplayName("F-PRD-05 E5 전체 계획이 실패하면 받을 때까지 다음 회차에 다시 요청하고, 정각이 아닌 회차의 것은 복구 계획이다")
    void retriesFullPlan() {
        scenario.trucks = request -> failed(CallReason.API_TIMEOUT);
        assertThat(requested("08:00")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(requested("08:10")).isEqualTo(RequestType.FULL_PLAN);
        scenario.trucks = request -> trucksOf(request, RefreshScenario::truck);
        assertThat(requested("08:20")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(rows.texts(
                        "SELECT DISTINCT is_recovery::text || ' ' || (valid_until = '%s')::text FROM relocation_plan"
                                .formatted(at("10:00"))))
                .containsExactly("true true");
        assertThat(requested("08:30")).isEqualTo(RequestType.TRUCK_TARGETS);
    }

    @Test
    @DisplayName("F-PRD-05 E5·E13 정각 회차가 부르지 못하고 끝나도 다음 회차에 전체 계획을 요청한다")
    void retriesFullPlanAfterUncalledRound() {
        scenario.refresh("08:00");
        scenario.backlog(new EventBacklog(State.LAGGED, State.DONE));
        scenario.refresh("10:00");
        assertThat(truckCall("10:00")).isEqualTo("FAILED STOCK_LAGGED");
        scenario.backlog(new EventBacklog(State.DONE, State.DONE));
        assertThat(requested("10:10")).isEqualTo(RequestType.FULL_PLAN);
    }

    @Test
    @DisplayName("F-PRD-05 E1 전체 목표만 실패한 회차 뒤에는 전체 계획을 다시 요청하지 않는다")
    void keepsPlanWhenTargetsFail() {
        scenario.refresh("08:00");
        scenario.trucks = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:10");
        assertThat(requested("08:20")).isEqualTo(RequestType.TRUCK_TARGETS);
    }

    @Test
    @DisplayName("F-PRD-05 E6 다른 계획의 목표가 온 센터는 목표를 모두 버리고 다음 회차에 전체 계획을 요청한다. 다른 센터는 저장한다")
    void dropsOtherPlan() {
        scenario.refresh("08:00");
        scenario.run("DELETE FROM outbox_event");
        scenario.trucks = request -> reply(
                target(S1, "plan-other", "DELIVERY", 9, null),
                target(S2, planId(at("08:00"), "C1"), "DELIVERY", 9, null),
                target(S3, planId(at("08:00"), "C2"), "DELIVERY", 9, null));
        scenario.refresh("08:10");

        assertThat(omissions()).containsExactly("PLAN_MISMATCH C1");
        assertThat(events("EV-PRD-03")).extracting(Saved::messageKey).containsExactly("C2");
        assertThat(truckCall("08:10")).isEqualTo("SUCCEEDED");
        scenario.trucks = request -> trucksOf(request, RefreshScenario::truck);
        assertThat(requested("08:20")).isEqualTo(RequestType.FULL_PLAN);
    }

    @Test
    @DisplayName("F-PRD-05 E12 목표가 모두 보류여도 재고 기준이 오면 계획을 저장하고 보낸다. 트럭은 실패로 센다(D-PRD-42)")
    void savesPlanWithoutTargets() {
        scenario.opsAnswers(List::of);
        scenario.run("UPDATE station_copy SET center_id = 'C1'");
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) ->
                        heldTarget(row.stationId(), plan("plan-1", sent.input().baseAt(), 3, 6, 12)));
        scenario.refresh("08:00");

        assertThat(truckCall("08:00")).isEqualTo("FAILED NO_RESULT");
        assertThat(rows.row("SELECT * FROM refresh_call WHERE api_type = 'TRUCK'"))
                .containsEntry("standard_station_count", 3)
                .containsEntry("held_station_count", 3);
        assertThat(events("EV-PRD-02")).hasSize(1);
        assertThat(events("EV-PRD-02")
                        .getFirst()
                        .payload()
                        .get("stations")
                        .valueStream()
                        .map(row -> row.get("direction").isNull()
                                && row.get("truckTargetStock").isNull())
                        .toList())
                .containsExactly(true, true, true);
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(sentPlans()).containsOnlyKeys("C1");
    }

    @Test
    @DisplayName("F-PRD-05 E7 재고 기준이 어긋난 대여소는 기준과 목표를 함께 버리고, 목표만 어긋나면 목표만 버린다")
    void dropsBadStandardsAndTargets() {
        scenario.station("001-S4", "C1");
        scenario.station("001-S5", "C1");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2, "001-S4", "001-S5"),
                RefreshScenario.center("C2", scenario.now(), S3)));
        scenario.trucks = request -> {
            var base = request.input().baseAt();
            return reply(
                    target(S1, "P1", "DELIVERY", 9, plan("P1", base, 5, 10, 21)),
                    target(S2, "P1", "DELIVERY", null, plan("P1", base, 0, 0, 20)),
                    target("001-S4", "P9", "DELIVERY", 9, plan("P1", base, 5, 10, 18)),
                    target("001-S5", "P1", "DELIVERY", 9, null),
                    target(S3, "P2", "FLY", 9, plan("P2", base, 5, 10, 18)));
        };
        scenario.refresh("08:00");

        assertThat(omissions())
                .containsExactly(
                        "BAD_STANDARD 001-S1 C1",
                        "BAD_TARGET 001-S2 C1",
                        "BAD_TARGET 001-S3 C2",
                        "BAD_TARGET 001-S4 C1",
                        "BAD_TARGET 001-S5 C1");
        assertThat(rows.texts("SELECT station_id FROM relocation_plan_station ORDER BY 1"))
                .containsExactly(S2, S3, "001-S4");
        assertThat(truckCall("08:00")).isEqualTo("FAILED NO_RESULT");
        assertThat(events("EV-PRD-02")).hasSize(2);
    }

    @Test
    @DisplayName("F-PRD-05 5단계 계획 번호나 구간이 갈리거나 이 회차에 시작하지 않으면 그 센터의 계획을 버린다. 기준이 없으면 NO_STANDARD다")
    void dropsBadPlans() {
        scenario.station("001-S4", "C3");
        scenario.opsAnswers(List::of);
        scenario.trucks = request -> {
            var base = request.input().baseAt();
            return reply(
                    target(S1, "P1", "DELIVERY", 9, plan("P1", base, 5, 10, 18)),
                    target(S2, "P2", "DELIVERY", 9, plan("P2", base, 5, 10, 18)),
                    target(S3, "P3", "DELIVERY", 9, plan("P3", base.plusMinutes(10), 5, 10, 18)),
                    RefreshScenario.held("001-S4", "RANGE_UNAVAILABLE"));
        };
        scenario.refresh("08:00");

        assertThat(omissions()).containsExactly("BAD_PLAN C1", "BAD_PLAN C2", "NO_STANDARD C3");
        assertThat(rows.count("relocation_plan")).isZero();
        assertThat(events("EV-PRD-02")).isEmpty();
        assertThat(requested("08:10")).isEqualTo(RequestType.FULL_PLAN);
    }

    @Test
    @DisplayName("D-PRD-34 AI가 기준을 주지 않은 센터 때문에 전체 계획을 되풀이하지 않는다. 새 센터가 생기면 전체 계획을 요청한다")
    void doesNotRepeatForCenterWithoutStandard() {
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> row.stationId().equals(S3)
                        ? RefreshScenario.held(S3, "RANGE_UNAVAILABLE")
                        : RefreshScenario.truck(sent, row));
        scenario.refresh("08:00");
        assertThat(omissions()).containsExactly("NO_STANDARD C2");
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(sentPlans()).containsOnlyKeys("C1");

        scenario.station("001-S4", "C3");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2),
                RefreshScenario.center("C2", scenario.now(), S3),
                RefreshScenario.center("C3", scenario.now(), "001-S4")));
        assertThat(requested("08:20")).isEqualTo(RequestType.FULL_PLAN);
    }

    @Test
    @DisplayName("D-PRD-34 계획에 든 대여소의 센터나 거치대 수가 바뀌어 기준이 맞지 않으면 전체 계획을 요청한다")
    void requestsFullPlanWhenStationChanged() {
        scenario.refresh("08:00");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1),
                RefreshScenario.center("C2", scenario.now(), S2, S3)));
        assertThat(requested("08:10")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(requested("08:20")).isEqualTo(RequestType.TRUCK_TARGETS);

        scenario.run("UPDATE station_copy SET rack_count = 17 WHERE station_id = '001-S1'");
        assertThat(requested("08:30")).isEqualTo(RequestType.FULL_PLAN);
    }

    private void stock(String stationId, String changedAt) {
        scenario.run("INSERT INTO station_stock (station_id, stock_seq, stock_count, changed_at) VALUES ('%s',1,5,'%s')"
                .formatted(stationId, at(changedAt)));
    }

    @Test
    @DisplayName("D-PRD-34 계획을 받은 뒤에 들어온 대여소는 재고를 아는 첫 회차에 전체 계획을 요청해 기준과 목표를 받는다")
    void requestsFullPlanForNewStation() {
        scenario.refresh("08:00");
        scenario.station("001-S4", "C1");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2, "001-S4"),
                RefreshScenario.center("C2", scenario.now(), S3)));
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);

        stock("001-S4", "08:12");
        assertThat(requested("08:20")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(requested("08:30")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(sentPlans().get("C1").stationIds()).containsExactlyInAnyOrder(S1, S2, "001-S4");
        assertThat(sentPlans().get("C1").validUntil()).isEqualTo(at("10:00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"HELD", "MISSING", "BAD_STANDARD"})
    @DisplayName("D-PRD-34 요청했는데 기준을 받지 못한 대여소 때문에 전체 계획을 되풀이하지 않는다")
    void doesNotRepeatForStationWithoutStandard(String answer) {
        scenario.refresh("08:00");
        scenario.station("001-S4", "C1");
        stock("001-S4", "08:05");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2, "001-S4"),
                RefreshScenario.center("C2", scenario.now(), S3)));
        scenario.trucks = request -> {
            String planId = planId(request.input().baseAt(), "C1");
            List<StationAnswer<TruckValue>> answers = request.input().stations().stream()
                    .filter(row -> !(row.stationId().equals("001-S4") && answer.equals("MISSING")))
                    .map(row -> !row.stationId().equals("001-S4")
                            ? RefreshScenario.truck(request, row)
                            : answer.equals("HELD") || request.input().requestType() == RequestType.TRUCK_TARGETS
                                    ? RefreshScenario.<TruckValue>held("001-S4", "PLAN_UNAVAILABLE")
                                    : target(
                                            "001-S4",
                                            planId,
                                            "DELIVERY",
                                            9,
                                            plan(planId, request.input().baseAt(), 5, 10, 21)))
                    .toList();
            return new ApiReply<>(1, 120, answers, null);
        };
        assertThat(requested("08:10")).isEqualTo(RequestType.FULL_PLAN);
        assertThat(requested("08:20")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(requested("08:30")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(sentPlans().get("C1").stationIds()).containsExactlyInAnyOrder(S1, S2);
    }

    @Test
    @DisplayName("F-PRD-05 5단계 계획의 끝이 다음 2시간 경계가 아니거나 시작이 예측 기준 시각이 아니면 그 센터의 계획만 버린다")
    void dropsPlanOutsidePeriod() {
        scenario.station("001-S4", "C3");
        scenario.opsAnswers(List::of);
        scenario.trucks = request -> {
            var base = request.input().baseAt();
            return reply(
                    target(S1, "P1", "DELIVERY", 9, new PlanAnswer("P1", base, at("10:30"), 5, 10, 18)),
                    target(S2, "P1", "DELIVERY", 9, new PlanAnswer("P1", base, at("10:30"), 5, 10, 18)),
                    target(S3, "P2", "DELIVERY", 9, new PlanAnswer("P2", at("08:20"), at("10:00"), 5, 10, 18)),
                    target("001-S4", "P3", "DELIVERY", 9, new PlanAnswer("P3", base, at("10:00"), 5, 10, 18)));
        };
        assertThat(requested("08:30")).isEqualTo(RequestType.FULL_PLAN);

        assertThat(omissions()).containsExactly("BAD_PLAN C1", "BAD_PLAN C2");
        assertThat(events("EV-PRD-02")).extracting(Saved::messageKey).containsExactly("C3");
    }

    @Test
    @DisplayName("API 3.3 계획의 대여소가 요청에 하나도 없는 센터는 지금 계획을 빼고 요청한다")
    void leavesOutEmptyPlan() {
        scenario.station("001-S4", "C2");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2),
                RefreshScenario.center("C2", scenario.now(), S3, "001-S4")));
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> row.stationId().equals("001-S4")
                        ? RefreshScenario.held("001-S4", "RANGE_UNAVAILABLE")
                        : RefreshScenario.truck(sent, row));
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET status = 'PAUSED' WHERE station_id = '001-S3'");
        assertThat(requested("08:10")).isEqualTo(RequestType.TRUCK_TARGETS);
        assertThat(sentPlans()).containsOnlyKeys("C1");
        assertThat(scenario.input().centers()).extracting(CenterInput::centerId).containsExactly("C1", "C2");
    }

    @Test
    @DisplayName("F-PRD-05 6단계 전체 계획에서 빠진 센터의 옛 계획은 다음 요청에 담지 않는다")
    void forgetsPlanOfDroppedCenter() {
        scenario.refresh("08:00");
        scenario.trucks = request -> trucksOf(
                request,
                (sent, row) -> row.stationId().equals(S3)
                        ? RefreshScenario.held(S3, "RANGE_UNAVAILABLE")
                        : RefreshScenario.truck(sent, row));
        scenario.refresh("10:00");
        scenario.refresh("10:10");
        assertThat(sentPlans()).containsOnlyKeys("C1");
        assertThat(sentPlans().get("C1").planId()).isEqualTo(planId(at("10:00"), "C1"));
    }
}
