package com.moduta.fieldops.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.fieldops.infra.event.consume.PredictionPlanHandler;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-09 흐름 1, E1, E7: EV-PRD-02·EV-PRD-03 수신·검증·저장 및 2-Pod 동시성 통합 테스트. */
@IntegrationTest
@SpringBootTest
class PredictionPlanIntakeIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String TENANT = "001";
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String CENTER_B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";
    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String S3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String S4 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004";
    private static final String S5_OTHER_CENTER = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632005";

    @Autowired
    PredictionPlanHandler handler;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime dbTime;

    @BeforeEach
    void setUp() {
        for (String table : List.of(
                "judgment_round",
                "truck_target",
                "station_stock_basis",
                "center_state",
                "ai_plan",
                "station_copy",
                "center_region",
                "center_copy")) {
            jdbc.sql("delete from " + table).update();
        }
        insertCenter(CENTER_A, "A센터");
        insertCenter(CENTER_B, "B센터");
        insertStation(S1, CENTER_A, 15);
        insertStation(S2, CENTER_A, 15);
        insertStation(S3, CENTER_A, 15);
        insertStation(S4, CENTER_A, 15);
        insertStation(S5_OTHER_CENTER, CENTER_B, 15);
    }

    @Test
    @DisplayName(
            "F-FOP-09 흐름 1: EV-PRD-02 정상 수신 시 ai_plan, station_stock_basis, truck_target(PLAN), center_state를 저장한다")
    void receiveRelocationPlanStoresPlanBasisAndInitialTargets() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        OffsetDateTime validFrom = now.minusMinutes(1);
        OffsetDateTime validUntil = now.plusHours(2);
        OffsetDateTime initialUntil = now.plusMinutes(9);

        handler.relocationPlan(planEvent(
                CENTER_A, "plan-0800", 100L, "policy-0800", "rl-v1", validFrom, validUntil, initialUntil, """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":7,"recommendedQty":4},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"COLLECT","truckTargetStock":9,"recommendedQty":3},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":1,"optimalStock":5,"maxStock":10,"direction":"NONE","truckTargetStock":null,"recommendedQty":null}
                ]
                """.formatted(
                                S1, S2, S3)));

        var state = jdbc.sql("select current_ai_plan_id, last_policy_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query((rs, i) -> List.of(rs.getString("current_ai_plan_id"), rs.getLong("last_policy_seq")))
                .single();
        assertThat(state).containsExactly("plan-0800", 100L);

        assertThat(count("ai_plan")).isEqualTo(1);
        assertThat(jdbc.sql("select source from ai_plan where center_id = ? and ai_plan_id = ?")
                        .params(CENTER_A, "plan-0800")
                        .query(String.class)
                        .single())
                .isEqualTo("EVENT");
        assertThat(count("station_stock_basis")).isEqualTo(3);
        assertThat(count("truck_target")).isEqualTo(3);

        var s1Target = jdbc.sql(
                        "select direction, target_stock, source, policy_seq from truck_target where station_id = ?")
                .param(S1)
                .query((rs, i) -> List.of(
                        rs.getString("direction"),
                        rs.getObject("target_stock"),
                        rs.getString("source"),
                        rs.getLong("policy_seq")))
                .single();
        assertThat(s1Target).containsExactly("DEPLOY", 7, "PLAN", 100L);

        var s3Target = jdbc.sql("select direction, target_stock from truck_target where station_id = ?")
                .param(S3)
                .query((rs, i) -> rs.getString("direction") + ":" + rs.getObject("target_stock"))
                .single();
        assertThat(s3Target).isEqualTo("NONE:null");
    }

    @Test
    @DisplayName(
            "F-FOP-09 흐름 1: EV-PRD-03 정상 수신 시 truck_target(TARGET)과 center_state.last_policy_seq를 갱신하고 누락 대여소는 NONE으로 바꾸지 않는다")
    void receiveTruckTargetsUpdatesTargetsAndPreservesMissingStations() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-0800",
                100L,
                "policy-0800",
                "rl-v1",
                now.minusMinutes(10),
                now.plusHours(2),
                now.minusMinutes(1),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"COLLECT","truckTargetStock":10,"recommendedQty":3}
                ]
                """.formatted(S1, S2)));

        // 먼저 101 회차에서 S1, S2 모두 수신
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 101L, "policy-0810", now.minusMinutes(1), now.plusMinutes(9), """
                [
                  {"stationId":"%s","direction":"DEPLOY","truckTargetStock":8},
                  {"stationId":"%s","direction":"COLLECT","truckTargetStock":9}
                ]
                """.formatted(
                                S1, S2)));

        // 다음 102 회차에서 S2가 목록에서 누락됨 -> S2는 NONE으로 덮지 않고 101 회차 행 유지
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 102L, "policy-0820", now.minusSeconds(10), now.plusMinutes(10), """
                [
                  {"stationId":"%s","direction":"NONE","truckTargetStock":null}
                ]
                """.formatted(
                                S1)));

        assertThat(jdbc.sql("select last_policy_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(102L);

        var s1 = jdbc.sql("select direction, target_stock, source, policy_seq from truck_target where station_id = ?")
                .param(S1)
                .query((rs, i) -> rs.getString("direction")
                        + ":"
                        + rs.getObject("target_stock")
                        + ":"
                        + rs.getString("source")
                        + ":"
                        + rs.getLong("policy_seq"))
                .single();
        assertThat(s1).isEqualTo("NONE:null:TARGET:102");

        var s2 = jdbc.sql("select direction, target_stock, policy_seq from truck_target where station_id = ?")
                .param(S2)
                .query((rs, i) ->
                        rs.getString("direction") + ":" + rs.getObject("target_stock") + ":" + rs.getLong("policy_seq"))
                .single();
        assertThat(s2).isEqualTo("COLLECT:9:101");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 1: 중복 대여소, 타 센터 대여소, 수용량 초과, 목표 범위 이탈 항목은 제외하고 유효 항목만 저장한다")
    void filtersInvalidAndDuplicateStationsWithoutDroppingValidOnes() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-0800",
                100L,
                "policy-0800",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":3},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"DEPLOY","truckTargetStock":10,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"DEPLOY","truckTargetStock":5,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"DEPLOY","truckTargetStock":4,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":20,"direction":"DEPLOY","truckTargetStock":5,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":6,"maxStock":12,"direction":"DEPLOY","truckTargetStock":5,"recommendedQty":2}
                ]
                """.formatted(S1, S2, S3, S3, S4, S5_OTHER_CENTER)));

        // S1: 기준·초기목표 모두 유효
        // S2: 기준은 유효하지만 DEPLOY 목표(10)가 optimal(6) 초과 -> 기준만 저장, truck_target 제외
        // S3: 중복 등장 -> 기준·목표 모두 제외
        // S4: maxStock(20) > rack_count(15) -> 기준·목표 모두 제외
        // S5: 타 센터 소속 -> 기준·목표 모두 제외
        List<String> basisIds = jdbc.sql("select station_id from station_stock_basis order by station_id")
                .query(String.class)
                .list();
        assertThat(basisIds).containsExactly(S1, S2);

        List<String> targetIds = jdbc.sql("select station_id from truck_target order by station_id")
                .query(String.class)
                .list();
        assertThat(targetIds).containsExactly(S1);
    }

    @Test
    @DisplayName("F-FOP-09 E1: 중복·역순 policySeq, 다른 planId, 만료된 EV-PRD-03은 무시하고 초기 목표 만료 EV-PRD-02는 재고 기준만 저장한다")
    void ignoresStaleDuplicateMismatchedAndExpiredEvents() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 초기 목표(initialTargetUntil)가 이미 끝난 늦은 EV-PRD-02 -> 재고 기준만 저장, truck_target 미저장
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-0800",
                100L,
                "policy-0800",
                "rl-v1",
                now.minusMinutes(20),
                now.plusHours(2),
                now.minusMinutes(10),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2}
                ]
                """.formatted(S1)));

        assertThat(count("station_stock_basis")).isEqualTo(1);
        assertThat(count("truck_target")).isZero();

        // 이미 만료된 EV-PRD-03 -> last_policy_seq도 올리지 않고 무시
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 105L, "policy-0810", now.minusMinutes(15), now.minusMinutes(5), """
                [{"stationId":"%s","direction":"DEPLOY","truckTargetStock":7}]
                """.formatted(
                                S1)));
        assertThat(lastPolicySeq(CENTER_A)).isEqualTo(100L);
        assertThat(count("truck_target")).isZero();

        // 다른 planId의 EV-PRD-03 -> 무시
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-other", 106L, "policy-0810", now.minusMinutes(1), now.plusMinutes(9), """
                [{"stationId":"%s","direction":"DEPLOY","truckTargetStock":7}]
                """.formatted(
                                S1)));
        assertThat(lastPolicySeq(CENTER_A)).isEqualTo(100L);
        assertThat(count("truck_target")).isZero();

        // 정상 107 회차 반영
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 107L, "policy-0820", now.minusMinutes(1), now.plusMinutes(9), """
                [{"stationId":"%s","direction":"DEPLOY","truckTargetStock":7}]
                """.formatted(
                                S1)));
        assertThat(lastPolicySeq(CENTER_A)).isEqualTo(107L);

        // 같은 순번(107) 재전달 및 더 오래된 순번(106) 역순 도착 -> 모두 무시
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 107L, "policy-0820", now.minusMinutes(1), now.plusMinutes(9), """
                [{"stationId":"%s","direction":"NONE","truckTargetStock":null}]
                """.formatted(
                                S1)));
        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 106L, "policy-0810", now.minusMinutes(1), now.plusMinutes(9), """
                [{"stationId":"%s","direction":"NONE","truckTargetStock":null}]
                """.formatted(
                                S1)));

        assertThat(jdbc.sql("select direction from truck_target where station_id = ?")
                        .param(S1)
                        .query(String.class)
                        .single())
                .isEqualTo("DEPLOY");
    }

    @Test
    @DisplayName("F-FOP-09 E7: FORECAST_ONLY 대여소는 정책 미적용으로 재고 기준만 저장하고 EV-PRD-03 대상에서도 제외한다")
    void forecastOnlyStationsStoreBasisOnlyAndIgnoreTruckTargets() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-forecast-only",
                200L,
                "policy-0800",
                "NONE",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_ONLY","minStock":2,"optimalStock":7,"maxStock":13,"direction":null,"truckTargetStock":null,"recommendedQty":null}
                ]
                """.formatted(S1)));

        // 정책 미적용 대여소뿐이면 ai_plan.initial_target_until은 NULL
        assertThat(jdbc.sql("select initial_target_until is null from ai_plan where center_id = ? and ai_plan_id = ?")
                        .params(CENTER_A, "plan-forecast-only")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select is_policy_applied from station_stock_basis where station_id = ?")
                        .param(S1)
                        .query(Boolean.class)
                        .single())
                .isFalse();
        assertThat(count("truck_target")).isZero();

        // EV-PRD-03에 FORECAST_ONLY 대여소가 와도 truck_target에 저장하지 않음
        handler.truckTargets(targetsEvent(
                CENTER_A,
                "plan-forecast-only",
                201L,
                "policy-0810",
                now.minusMinutes(1),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","direction":"DEPLOY","truckTargetStock":5}]
                """.formatted(S1)));
        assertThat(count("truck_target")).isZero();
    }

    @Test
    @DisplayName("F-FOP-09 2-Pod 동시성: 같은 센터의 EV-PRD-03 두 회차를 동시에 수신해도 더 큰 policySeq가 최종 유지된다")
    void concurrentTruckTargetsKeepHighestPolicySeq() throws Exception {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-concurrent",
                100L,
                "policy-0800",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":5,"recommendedQty":2}
                ]
                """.formatted(S1)));

        EventEnvelope older = targetsEvent(
                CENTER_A,
                "plan-concurrent",
                101L,
                "policy-0810",
                now.minusMinutes(1),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","direction":"DEPLOY","truckTargetStock":6}]
                """.formatted(S1));
        EventEnvelope newer = targetsEvent(
                CENTER_A,
                "plan-concurrent",
                102L,
                "policy-0820",
                now.minusMinutes(1),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","direction":"COLLECT","truckTargetStock":11}]
                """.formatted(S1));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                await(start);
                handler.truckTargets(older);
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                await(start);
                handler.truckTargets(newer);
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(lastPolicySeq(CENTER_A)).isEqualTo(102L);
        var saved = jdbc.sql("select direction, target_stock, policy_seq from truck_target where station_id = ?")
                .param(S1)
                .query((rs, i) ->
                        rs.getString("direction") + ":" + rs.getObject("target_stock") + ":" + rs.getLong("policy_seq"))
                .single();
        assertThat(saved).isEqualTo("COLLECT:11:102");
    }

    @Test
    @DisplayName("F-FOP-09 2-Pod 동시성: 같은 센터의 EV-PRD-02와 더 큰 순번의 EV-PRD-02를 동시에 수신해도 최신 계획이 유지된다")
    void concurrentRelocationPlansKeepHighestPolicySeq() throws Exception {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        EventEnvelope plan1 = planEvent(
                CENTER_A,
                "plan-1",
                300L,
                "policy-1",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2}
                ]
                """.formatted(S1));
        EventEnvelope plan2 = planEvent(
                CENTER_A,
                "plan-2",
                301L,
                "policy-2",
                "rl-v2",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":3,"optimalStock":9,"maxStock":14,"direction":"COLLECT","truckTargetStock":12,"recommendedQty":3}
                ]
                """.formatted(S1));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                await(start);
                handler.relocationPlan(plan1);
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                await(start);
                handler.relocationPlan(plan2);
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(lastPolicySeq(CENTER_A)).isEqualTo(301L);
        assertThat(jdbc.sql("select current_ai_plan_id from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(String.class)
                        .single())
                .isEqualTo("plan-2");
        assertThat(jdbc.sql("select direction, target_stock, policy_seq from truck_target where station_id = ?")
                        .param(S1)
                        .query((rs, i) -> rs.getString("direction")
                                + ":"
                                + rs.getObject("target_stock")
                                + ":"
                                + rs.getLong("policy_seq"))
                        .single())
                .isEqualTo("COLLECT:12:301");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 1: 다른 지자체 이벤트는 UnreadableEventException으로 거절한다")
    void rejectsMismatchedTenantEvent() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        EventEnvelope wrongTenant =
                new EventEnvelope(UUID.randomUUID(), "EV-PRD-02", 1, now, "002", json.readTree("""
                        {
                          "tenantId":"002","centerId":"%s","planId":"p1","baseAt":"%s",
                          "policySeq":1,"policyId":"pol1","policyModelVersion":"v1",
                          "validFrom":"%s","validUntil":"%s","initialTargetUntil":"%s","stations":[]
                        }
                        """.formatted(
                                CENTER_A, now, now, now.plusHours(2), now.plusMinutes(10))));

        assertThatThrownBy(() -> handler.relocationPlan(wrongTenant)).isInstanceOf(UnreadableEventException.class);

        EventEnvelope wrongPayloadTenant =
                new EventEnvelope(UUID.randomUUID(), "EV-PRD-03", 1, now, TENANT, json.readTree("""
                        {
                          "tenantId":"002","centerId":"%s","planId":"p1","baseAt":"%s",
                          "policySeq":1,"policyId":"pol1","policyModelVersion":"v1",
                          "validFrom":"%s","validUntil":"%s","stations":[]
                        }
                        """.formatted(
                                CENTER_A, now, now, now.plusMinutes(10))));
        assertThatThrownBy(() -> handler.truckTargets(wrongPayloadTenant)).isInstanceOf(UnreadableEventException.class);
    }

    @Test
    @DisplayName("F-FOP-09 E1: EV-PRD-02의 같거나 오래된 policySeq와 2시간 구간 만료 이벤트는 무시한다")
    void ignoresStaleDuplicateAndExpiredRelocationPlan() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 2시간 구간 자체가 이미 끝난 EV-PRD-02 -> 무시
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-expired",
                50L,
                "policy-expired",
                "rl-v1",
                now.minusHours(3),
                now.minusHours(1),
                now.minusHours(2),
                """
                [{"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2}]
                """.formatted(S1)));
        assertThat(count("ai_plan")).isZero();
        assertThat(lastPolicySeq(CENTER_A)).isZero();

        // 정상 계획 100 반영
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-100",
                100L,
                "policy-100",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2}]
                """.formatted(S1)));

        // 같은 순번(100) 및 더 오래된 순번(99) EV-PRD-02 -> 변경 없이 무시
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-dup",
                100L,
                "policy-dup",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","applyType":"FORECAST_POLICY","minStock":1,"optimalStock":4,"maxStock":10,"direction":"NONE","truckTargetStock":null,"recommendedQty":null}]
                """.formatted(S1)));
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-old",
                99L,
                "policy-old",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [{"stationId":"%s","applyType":"FORECAST_POLICY","minStock":1,"optimalStock":4,"maxStock":10,"direction":"NONE","truckTargetStock":null,"recommendedQty":null}]
                """.formatted(S1)));

        assertThat(jdbc.sql("select current_ai_plan_id from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(String.class)
                        .single())
                .isEqualTo("plan-100");
        assertThat(count("ai_plan")).isEqualTo(1);
        assertThat(jdbc.sql("select direction from truck_target where station_id = ?")
                        .param(S1)
                        .query(String.class)
                        .single())
                .isEqualTo("DEPLOY");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 1: EV-PRD-03의 중복 대여소, 타 센터 대여소, 범위 이탈 항목은 제외하고 유효 항목만 저장한다")
    void filtersInvalidAndDuplicateStationsInTruckTargets() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-0800",
                100L,
                "policy-0800",
                "rl-v1",
                now.minusMinutes(10),
                now.plusHours(2),
                now.minusMinutes(1),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":6,"recommendedQty":2}
                ]
                """.formatted(S1, S2, S3, S4)));

        handler.truckTargets(targetsEvent(
                CENTER_A, "plan-0800", 101L, "policy-0810", now.minusMinutes(1), now.plusMinutes(9), """
                [
                  {"stationId":"%s","direction":"DEPLOY","truckTargetStock":7},
                  {"stationId":"%s","direction":"COLLECT","truckTargetStock":5},
                  {"stationId":"%s","direction":"NONE","truckTargetStock":3},
                  {"stationId":"%s","direction":"DEPLOY","truckTargetStock":5},
                  {"stationId":"%s","direction":"DEPLOY","truckTargetStock":6},
                  {"stationId":"%s","direction":"DEPLOY","truckTargetStock":5}
                ]
                """.formatted(
                                S1, S2, S3, S4, S4, S5_OTHER_CENTER)));

        // S1만 유효 (S2: COLLECT < optimal, S3: NONE인데 targetStock != null, S4: 중복, S5: 타 센터)
        List<String> targetIds = jdbc.sql("select station_id from truck_target order by station_id")
                .query(String.class)
                .list();
        assertThat(targetIds).containsExactly(S1);
    }

    @Test
    @DisplayName("F-FOP-09 E7: 같은 센터에 FORECAST_POLICY와 FORECAST_ONLY가 섞여 있을 때 대여소 단위로 구분 저장하고 다음 계획에서 복귀한다")
    void handlesMixedPolicyTypesAndRecoveryToForecastPolicy() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-mixed",
                200L,
                "policy-200",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":7,"recommendedQty":3},
                  {"stationId":"%s","applyType":"FORECAST_ONLY","minStock":2,"optimalStock":8,"maxStock":14,"direction":null,"truckTargetStock":null,"recommendedQty":null}
                ]
                """.formatted(S1, S2)));

        // 정책 적용 대여소가 1개 이상이므로 initial_target_until 유지, S1만 truck_target 저장
        assertThat(jdbc.sql("select initial_target_until is not null from ai_plan where ai_plan_id = ?")
                        .param("plan-mixed")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select station_id from truck_target")
                        .query(String.class)
                        .list())
                .containsExactly(S1);

        // 다음 EV-PRD-02에서 S2가 FORECAST_POLICY로 복귀
        handler.relocationPlan(planEvent(
                CENTER_A,
                "plan-recovered",
                201L,
                "policy-201",
                "rl-v1",
                now.minusMinutes(1),
                now.plusHours(2),
                now.plusMinutes(9),
                """
                [
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":7,"recommendedQty":3},
                  {"stationId":"%s","applyType":"FORECAST_POLICY","minStock":2,"optimalStock":8,"maxStock":14,"direction":"COLLECT","truckTargetStock":11,"recommendedQty":2}
                ]
                """.formatted(S1, S2)));

        assertThat(jdbc.sql("select is_policy_applied from station_stock_basis where ai_plan_id = ? and station_id = ?")
                        .params("plan-recovered", S2)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select direction from truck_target where station_id = ?")
                        .param(S2)
                        .query(String.class)
                        .single())
                .isEqualTo("COLLECT");
    }

    private void insertCenter(String centerId, String name) {
        jdbc.sql("""
                insert into center_copy(center_id, center_version, center_name, address, latitude, longitude, use_status)
                values(?, 1, ?, '서울시 테스트구', 37.5665, 126.9780, 'ENABLED')
                """).params(centerId, name).update();
        jdbc.sql("insert into center_state(center_id) values(?) on conflict do nothing")
                .param(centerId)
                .update();
    }

    private void insertStation(String stationId, String centerId, int rackCount) {
        jdbc.sql("""
                insert into station_copy(station_id, station_version, district_code, admin_dong_code, latitude, longitude, rack_count, status, center_id)
                values(?, 1, '01000', '9999911111', 37.5665, 126.9780, ?, 'OPERATING', ?)
                """).params(stationId, rackCount, centerId).update();
    }

    private EventEnvelope planEvent(
            String centerId,
            String planId,
            long policySeq,
            String policyId,
            String modelVersion,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            OffsetDateTime initialTargetUntil,
            String stationsJson) {
        String payload = """
                {
                  "tenantId": "%s",
                  "centerId": "%s",
                  "planId": "%s",
                  "baseAt": "%s",
                  "policySeq": %d,
                  "policyId": "%s",
                  "policyModelVersion": "%s",
                  "validFrom": "%s",
                  "validUntil": "%s",
                  "initialTargetUntil": "%s",
                  "stations": %s
                }
                """.formatted(
                        TENANT,
                        centerId,
                        planId,
                        validFrom,
                        policySeq,
                        policyId,
                        modelVersion,
                        validFrom,
                        validUntil,
                        initialTargetUntil,
                        stationsJson);
        return new EventEnvelope(UUID.randomUUID(), "EV-PRD-02", 1, validFrom, TENANT, json.readTree(payload));
    }

    private EventEnvelope targetsEvent(
            String centerId,
            String planId,
            long policySeq,
            String policyId,
            OffsetDateTime validFrom,
            OffsetDateTime validUntil,
            String stationsJson) {
        String payload = """
                {
                  "tenantId": "%s",
                  "centerId": "%s",
                  "planId": "%s",
                  "baseAt": "%s",
                  "policySeq": %d,
                  "policyId": "%s",
                  "policyModelVersion": "rl-v1",
                  "validFrom": "%s",
                  "validUntil": "%s",
                  "stations": %s
                }
                """.formatted(
                        TENANT, centerId, planId, validFrom, policySeq, policyId, validFrom, validUntil, stationsJson);
        return new EventEnvelope(UUID.randomUUID(), "EV-PRD-03", 1, validFrom, TENANT, json.readTree(payload));
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private long lastPolicySeq(String centerId) {
        return jdbc.sql("select last_policy_seq from center_state where center_id = ?")
                .param(centerId)
                .query(Long.class)
                .single();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
