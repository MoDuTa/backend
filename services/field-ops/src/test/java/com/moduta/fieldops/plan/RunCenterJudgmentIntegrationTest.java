package com.moduta.fieldops.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.fieldops.application.plan.RunCenterJudgment;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentOutcome;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentRequest;
import com.moduta.fieldops.application.plan.RunCenterJudgment.JudgmentTrigger;
import com.moduta.fieldops.application.status.RefreshFieldStatus;
import com.moduta.fieldops.infra.client.PredictionHttpClient;
import com.moduta.fieldops.infra.client.RentalHttpClient;
import com.moduta.fieldops.infra.client.ReportHttpClient;
import com.moduta.fieldops.infra.scheduler.RelocationJudgmentScheduler;
import java.sql.Types;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-09 정기(2시간·10분)·수시(RECALC) 재배치 판단 오케스트레이션 및 예외 흐름(E3, E5, E6, E8) 통합 테스트. */
@IntegrationTest
@SpringBootTest
class RunCenterJudgmentIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String DRIVER_1 = "drv-j-001";
    private static final String SESSION_1 = "sess-j-001";

    @Autowired
    RunCenterJudgment runCenterJudgment;

    @Autowired
    RefreshFieldStatus refreshFieldStatus;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DatabaseTime dbTime;

    @Autowired
    JsonMapper json;

    @MockitoBean
    RentalHttpClient rentalClient;

    @MockitoBean
    ReportHttpClient reportClient;

    @MockitoBean
    PredictionHttpClient predictionClient;

    @BeforeEach
    void setUp() {
        for (String table : List.of(
                "outbox_event",
                "task_assignment_change",
                "skip_cooldown",
                "task_bike",
                "visit_task",
                "visit",
                "recovery_target",
                "station_status",
                "judgment_round",
                "truck_target",
                "station_stock_basis",
                "center_state",
                "ai_plan",
                "driver_session",
                "driver",
                "station_copy",
                "center_copy",
                "relocation_departure_time",
                "tenant_snapshot")) {
            jdbc.sql("delete from " + table).update();
        }
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                insert into tenant_snapshot(singleton_id, current_status, applied_no, applied_at, latest_change_no, history_checked_no)
                values (1, 'ACTIVE', 1, :now, 1, 1)
                """).param("now", now, Types.TIMESTAMP_WITH_TIMEZONE).update();
        jdbc.sql("""
                insert into center_copy(center_id, center_name, address, latitude, longitude, use_status, center_version)
                values (:c, 'A센터', '서울시 중구', 37.5665, 126.9780, 'ENABLED', 1)
                """).param("c", CENTER_A).update();
        jdbc.sql("insert into center_state(center_id) values (:c)")
                .param("c", CENTER_A)
                .update();
        insertStation(S1, 37.5675, 126.9790, 20);
        insertStation(S2, 37.5685, 126.9800, 20);
        insertDriver(DRIVER_1, SESSION_1, 5, 0, now);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 1~5: PLAN_EVENT 실행 시 트랜잭션 밖에서 현장 현황을 갱신하고 판단·OR-Tools·확정 저장과 judgment_round를 완료한다")
    void runsFullJudgmentEndToEndOutsideTransactionForExternalCalls() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-e2e", 10L, now);

        AtomicBoolean rentalTxActive = new AtomicBoolean(true);
        when(rentalClient.fieldStatus()).thenAnswer(inv -> {
            rentalTxActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return rentalResponse(now, """
                    [{"stationId":"%s","availableCount":1},{"stationId":"%s","availableCount":16}]
                    """.formatted(S1, S2), "[]");
        });
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(emptyReportPage());

        var result = runCenterJudgment.execute(JudgmentRequest.forEvent(CENTER_A, JudgmentTrigger.PLAN_EVENT, now));

        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(result.roundResult()).isEqualTo("AI_TARGET");
        assertThat(result.planVersion()).isEqualTo(1L);
        assertThat(result.assignedVisitCount()).isGreaterThanOrEqualTo(1);
        assertThat(rentalTxActive.get()).isFalse();

        var round = jdbc.sql("""
                select trigger_type, result, reason, ai_station_count, plan_version, finished_at is not null as finished
                  from judgment_round
                 where center_id = :c
                """)
                .param("c", CENTER_A)
                .query((rs, i) -> rs.getString("trigger_type")
                        + ":"
                        + rs.getString("result")
                        + ":"
                        + rs.getString("reason")
                        + ":"
                        + rs.getInt("ai_station_count")
                        + ":"
                        + rs.getLong("plan_version")
                        + ":"
                        + rs.getBoolean("finished"))
                .single();
        assertThat(round).isEqualTo("PLAN_EVENT:AI_TARGET:null:2:1:true");

        assertThat(jdbc.sql("select applied_rule from station_status where station_id = ?")
                        .param(S1)
                        .query(String.class)
                        .single())
                .isEqualTo("AI_TARGET");
        assertThat(jdbc.sql("select count(*) from visit where driver_id = ? and status = 'PLANNED'")
                        .param(DRIVER_1)
                        .query(Long.class)
                        .single())
                .isGreaterThanOrEqualTo(1L);
    }

    @Test
    @DisplayName("F-FOP-09 E6: 동일 (center_id, round_at) 회차를 두 번째 실행하면 ALREADY_CLAIMED로 중복 실행을 막는다")
    void preventsDuplicateExecutionForSameRound() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-e6", 10L, now);
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(now, """
                        [{"stationId":"%s","availableCount":1}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(emptyReportPage());

        var first = runCenterJudgment.execute(JudgmentRequest.forEvent(CENTER_A, JudgmentTrigger.TARGET_EVENT, now));
        var second = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, now));

        assertThat(first.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(second.outcome()).isEqualTo(JudgmentOutcome.ALREADY_CLAIMED);
        assertThat(jdbc.sql("select count(*) from judgment_round where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
    }

    @Test
    @DisplayName("F-FOP-09 E8: 출발 시간이 미설정이면 judgment_round를 HOLD / DEPARTURE_TIME_MISSING으로 기록하고 중단한다")
    void holdsWhenDepartureTimeIsMissing() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        // relocation_departure_time 미삽입
        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, now));

        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.DEPARTURE_TIME_MISSING);
        assertThat(result.roundResult()).isEqualTo("HOLD");
        assertThat(result.reason()).isEqualTo("DEPARTURE_TIME_MISSING");

        var saved = jdbc.sql("select result, reason from judgment_round where center_id = ?")
                .param(CENTER_A)
                .query((rs, i) -> rs.getString("result") + ":" + rs.getString("reason"))
                .single();
        assertThat(saved).isEqualTo("HOLD:DEPARTURE_TIME_MISSING");
    }

    @Test
    @DisplayName("F-FOP-09 E5: 재고 기준 미수신 시 API-PRD-07로 1회 복구(QUERY)하고, NO_PLAN이면 일반 작업은 보류하되 고장 회수는 정상 배정한다")
    void recoversViaApiPrd07WhenBasisMissingAndStillAssignsBrokenOnNoPlan() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));

        // Case 1: API-PRD-07 VALID 응답 -> source='QUERY', recommended_qty=null, initial_target_until=null로 저장 후 판단
        when(predictionClient.planState(CENTER_A)).thenReturn(json.readTree("""
                {
                  "data": {
                    "centerId": "%s",
                    "planStatus": "VALID",
                    "refreshStatus": "FRESH",
                    "planId": "plan-query-1",
                    "validFrom": "%s",
                    "validUntil": "%s",
                    "lastPolicySeq": 20,
                    "targetSource": "TARGET",
                    "targetValidFrom": "%s",
                    "targetValidUntil": "%s",
                    "stations": [
                      {"stationId":"%s","minStock":3,"optimalStock":8,"maxStock":14,"direction":"DEPLOY","truckTargetStock":7}
                    ]
                  }
                }
                """.formatted(
                        CENTER_A, now.minusMinutes(5), now.plusHours(2), now.minusMinutes(1), now.plusMinutes(9), S1)));
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(now, """
                        [{"stationId":"%s","availableCount":2}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(emptyReportPage());

        var recovered =
                runCenterJudgment.execute(JudgmentRequest.forEvent(CENTER_A, JudgmentTrigger.TARGET_EVENT, now));
        assertThat(recovered.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        verify(predictionClient).planState(CENTER_A);
        assertThat(jdbc.sql("select source from ai_plan where center_id = ? and ai_plan_id = 'plan-query-1'")
                        .param(CENTER_A)
                        .query(String.class)
                        .single())
                .isEqualTo("QUERY");
        assertThat(jdbc.sql("select initial_target_until is null from ai_plan where ai_plan_id = 'plan-query-1'")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select recommended_qty is null from station_stock_basis where ai_plan_id = 'plan-query-1'")
                        .query(Boolean.class)
                        .single())
                .isTrue();

        // Case 2: 계획 제거 후 API-PRD-07 NO_PLAN -> 일반 작업은 HOLD(BASIS_MISSING), 고장 회수(BROKEN_RECOVER)는 정상 배정
        jdbc.sql("update center_state set current_ai_plan_id = null, last_policy_seq = 0 where center_id = ?")
                .param(CENTER_A)
                .update();
        jdbc.sql("delete from truck_target").update();
        jdbc.sql("delete from station_stock_basis").update();
        jdbc.sql("delete from ai_plan").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();

        when(predictionClient.planState(CENTER_A)).thenReturn(json.readTree("""
                {"data": {"centerId": "%s", "planStatus": "NO_PLAN"}}
                """.formatted(CENTER_A)));
        OffsetDateTime nextRound = now.plusMinutes(10);
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(nextRound, """
                        [{"stationId":"%s","availableCount":1}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000777","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S1)));

        var noPlan =
                runCenterJudgment.execute(JudgmentRequest.forEvent(CENTER_A, JudgmentTrigger.TARGET_EVENT, nextRound));
        assertThat(noPlan.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(noPlan.roundResult()).isEqualTo("HOLD");
        assertThat(noPlan.reason()).isEqualTo("BASIS_MISSING");

        // 일반 재배치 작업은 없고, 고장 회수 작업만 배정됨
        List<String> workTypes = jdbc.sql(
                        "select work_type from visit_task where status = 'OPEN' and visit_id is not null")
                .query(String.class)
                .list();
        assertThat(workTypes).containsExactly("BROKEN_RECOVER");
    }

    @Test
    @DisplayName("F-FOP-09 E3: 현장 현황 조회 실패 시 judgment_round를 FAILED로 기록하고 기존 계획을 유지한다")
    void recordsFailedAndKeepsExistingPlanWhenFieldStatusFails() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-e3", 10L, now);

        when(rentalClient.fieldStatus()).thenThrow(new IllegalStateException("rental 503"));

        var result = runCenterJudgment.execute(JudgmentRequest.forEvent(CENTER_A, JudgmentTrigger.PLAN_EVENT, now));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.FIELD_STATUS_FAILED);
        assertThat(result.roundResult()).isEqualTo("FAILED");
        assertThat(result.reason()).isEqualTo("RENTAL_FAILED");
        assertThat(jdbc.sql("select plan_version from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName(
            "F-FOP-09 수시 재계산(RECALC): recalc_requested_seq > recalc_done_seq일 때 judgment_round 없이 부분 재계산하고 recalc_done_seq를 올린다")
    void executesPendingRecalcWithoutInsertingJudgmentRound() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-recalc", 10L, now);
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 1, :now)
                """)
                .param("s1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("update center_state set recalc_requested_seq = 4, recalc_done_seq = 1 where center_id = ?")
                .param(CENTER_A)
                .update();

        RelocationJudgmentScheduler scheduler =
                new RelocationJudgmentScheduler(jdbc, dbTime, refreshFieldStatus, runCenterJudgment);
        scheduler.runPendingRecalcs();

        assertThat(jdbc.sql("select count(*) from judgment_round where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isZero();
        var state = jdbc.sql("select plan_version, recalc_done_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query((rs, i) -> rs.getLong("plan_version") + ":" + rs.getLong("recalc_done_seq"))
                .single();
        assertThat(state).isEqualTo("1:4");
    }

    private void insertDepartureTime(LocalTime time) {
        jdbc.sql("insert into relocation_departure_time(departure_time, updated_by) values (:t, 'admin-1')")
                .param("t", time)
                .update();
    }

    private void insertValidPlanAndTargets(String planId, long seq, OffsetDateTime now) {
        jdbc.sql("""
                insert into ai_plan(
                    center_id, ai_plan_id, policy_seq, policy_id, policy_version,
                    window_start, window_end, initial_target_until, source, received_at
                ) values (:c, :p, :seq, 'pol-1', 'v1', :ws, :we, :itu, 'EVENT', :now)
                """)
                .param("c", CENTER_A)
                .param("p", planId)
                .param("seq", seq)
                .param("ws", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("we", now.plusHours(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("itu", now.plusMinutes(10), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("update center_state set current_ai_plan_id = :p, last_policy_seq = :seq where center_id = :c")
                .param("p", planId)
                .param("seq", seq)
                .param("c", CENTER_A)
                .update();
        jdbc.sql("""
                insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                values (:c, :p, :s1, 3, 8, 14, true, 5),
                       (:c, :p, :s2, 3, 8, 14, true, 5)
                """)
                .param("c", CENTER_A)
                .param("p", planId)
                .param("s1", S1)
                .param("s2", S2)
                .update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:s1, :c, :p, :seq, 'pol-1', 'DEPLOY', 6, :vf, :vu, 'PLAN'),
                       (:s2, :c, :p, :seq, 'pol-1', 'COLLECT', 10, :vf, :vu, 'PLAN')
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("c", CENTER_A)
                .param("p", planId)
                .param("seq", seq)
                .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("vu", now.plusMinutes(10), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertStation(String stationId, double lat, double lon, int rackCount) {
        jdbc.sql("""
                insert into station_copy(
                    station_id, district_code, admin_dong_code, latitude, longitude,
                    rack_count, status, station_version, center_id
                ) values (:id, '11140', '1114055000', :lat, :lon, :rack, 'OPERATING', 1, :c)
                """)
                .param("id", stationId)
                .param("lat", lat)
                .param("lon", lon)
                .param("rack", rackCount)
                .param("c", CENTER_A)
                .update();
    }

    private void insertDriver(String driverId, String sessionId, int normalLoad, int brokenLoad, OffsetDateTime now) {
        jdbc.sql("""
                insert into driver(
                    driver_id, driver_name, account_status, account_version,
                    center_id, active_session_id, normal_load, broken_load
                ) values (:d, '기사1', 'ACTIVE', 1, :c, :s, :nl, :bl)
                """)
                .param("d", driverId)
                .param("c", CENTER_A)
                .param("s", sessionId)
                .param("nl", normalLoad)
                .param("bl", brokenLoad)
                .update();
        jdbc.sql("""
                insert into driver_session(session_id, driver_id, center_id, status, started_at)
                values (:s, :d, :c, 'ACTIVE', :now)
                """)
                .param("s", sessionId)
                .param("d", driverId)
                .param("c", CENTER_A)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private JsonNode rentalResponse(OffsetDateTime baseAt, String stationsJson, String stationTargetsJson) {
        return json.readTree("""
                {
                  "data": {
                    "baseAt": "%s",
                    "stations": %s,
                    "stationTargets": %s,
                    "outsideTargets": []
                  }
                }
                """.formatted(baseAt, stationsJson, stationTargetsJson));
    }

    private JsonNode emptyReportPage() {
        return json.readTree("""
                {"data": [], "page": {"size": 500, "nextCursor": null}}
                """);
    }
}
