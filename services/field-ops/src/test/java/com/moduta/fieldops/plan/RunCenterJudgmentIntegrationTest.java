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
                "not_found_report",
                "scan",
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
        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));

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

    @Test
    @DisplayName("F-FOP-09 RECALC: 사본 기준 시각(stock_as_of) 이후 확정된 정상 수거 스캔을 반영해 완료 작업을 중복 재배정하지 않는다")
    void recalcAppliesConfirmedScansAfterStockAsOfWithoutReassigning() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-recalc-scan", 10L, now);
        // S2: 사본 재고 16대, 목표 10대(수거 6대 필요) -> 스캔 확정 6대 이후 실제 재고 10대
        jdbc.sql("insert into station_status(station_id, available_count, stock_as_of) values (:s2, 16, :asOf)")
                .param("s2", S2)
                .param("asOf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        for (int i = 1; i <= 6; i++) {
            jdbc.sql("""
                    insert into scan(
                        scan_id, driver_id, session_id, bike_no, scan_type, status,
                        station_id, load_type, scanned_at, settled_at
                    ) values (
                        :id, :d, :sess, :bike, 'NORMAL_COLLECT', 'CONFIRMED',
                        :s2, 'NORMAL', :ts, :ts
                    )
                    """)
                    .param("id", "scan-c-" + i)
                    .param("d", DRIVER_1)
                    .param("sess", SESSION_1)
                    .param("bike", String.format("001-%06d", 800000 + i))
                    .param("s2", S2)
                    .param("ts", now.minusMinutes(1), Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }
        jdbc.sql("update center_state set recalc_requested_seq = 1, recalc_done_seq = 0 where center_id = ?")
                .param(CENTER_A)
                .update();

        var result = runCenterJudgment.execute(JudgmentRequest.forRecalc(CENTER_A, 1L));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(jdbc.sql("select count(*) from visit_task where station_id = ? and status = 'OPEN'")
                        .param(S2)
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-FOP-09 사전 필터 제외: 작업 중 잠금 불가로 제외된 기사의 기존 예정 작업(S2 수거 6대)이 타 기사에게 중복 배정되지 않는다")
    void excludedDriverPreservedTasksAreNotDuplicatedToOtherDrivers() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-excl", 10L, now);

        String driver2 = "drv-j-002";
        String session2 = "sess-j-002";
        insertDriver(driver2, session2, 0, 0, now);

        // DRIVER_1: 정상 4대·고장 1대 적재 + S1 배치 5대 WORKING -> 사전 필터 LOCKED_NODE_INFEASIBLE로 제외
        // DRIVER_1은 S2 수거 6대 PLANNED 보유
        jdbc.sql("update driver set normal_load = 4, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 1, :now), (:s2, 16, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('v-ex-w', :d1, :s1, :c, 'STATION', :st1, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-ex-w', :c, :st1, 'NORMAL_DEPLOY', 'v-ex-w', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-ex-p', :d1, :s1, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-ex-p', :c, :st2, 'NORMAL_COLLECT', 'v-ex-p', 'OPEN', 6, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st2", S2).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);

        // DRIVER_2에게 S2 수거가 중복 배정되지 않아야 함(총 OPEN 수거 수량 = 6대)
        Integer totalOpenS2Collect =
                jdbc.sql("""
                select coalesce(sum(assigned_qty - done_qty), 0)
                  from visit_task
                 where station_id = ?
                   and work_type = 'NORMAL_COLLECT'
                   and status = 'OPEN'
                """).param(S2).query(Integer.class).single();
        assertThat(totalOpenS2Collect).isEqualTo(6);
    }

    @Test
    @DisplayName("F-FOP-09 PARTIAL 꼬리 노드 수 분할: WORKING+예정 4곳 및 12대 분할+후속 2곳에서도 유효 예정 방문이 취소·미배정되지 않는다")
    void partialHeadSplitByNodeBudgetPreservesAllValidPlannedVisits() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));

        String s3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
        String s4 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004";
        String s5 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632005";
        insertStation(s3, 37.5695, 126.9810, 20);
        insertStation(s4, 37.5705, 126.9820, 20);
        insertStation(s5, 37.5715, 126.9830, 20);

        // Case A: WORKING 1곳(S1 배치 2) + PLANNED 4곳(S2~S5 배치 2씩), 기사 적재 10대
        jdbc.sql("update driver set normal_load = 10 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertPlanForStations("plan-part-a", 10L, now, List.of(S1, S2, s3, s4, s5), "DEPLOY", 4);
        for (String st : List.of(S1, S2, s3, s4, s5)) {
            jdbc.sql("insert into station_status(station_id, available_count, stock_as_of) values (:s, 2, :now)")
                    .param("s", st)
                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('vp-w', :d1, :s1, :c, 'STATION', :st, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tp-w', :c, :st, 'NORMAL_DEPLOY', 'vp-w', 'OPEN', 2, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st", S1).update();

        List<String> plannedList = List.of(S2, s3, s4, s5);
        for (int i = 0; i < plannedList.size(); i++) {
            String st = plannedList.get(i);
            jdbc.sql("""
                    insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                    values (:vid, :d1, :s1, :c, 'STATION', :st, :seq, 'PLANNED', 'AUTO', false, :now, 0)
                    """)
                    .param("vid", "vp-" + (i + 2))
                    .param("d1", DRIVER_1)
                    .param("s1", SESSION_1)
                    .param("c", CENTER_A)
                    .param("st", st)
                    .param("seq", i + 2)
                    .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
            jdbc.sql("""
                    insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                    values (:tid, :c, :st, 'NORMAL_DEPLOY', :vid, 'OPEN', 2, 0, 3, 'AI_TARGET', 'AUTO', 0)
                    """)
                    .param("tid", "tp-" + (i + 2))
                    .param("c", CENTER_A)
                    .param("st", st)
                    .param("vid", "vp-" + (i + 2))
                    .update();
        }

        // 두 번 연속 PARTIAL 판단에도 예정 4곳 모두 유지되고 미배정 0대
        OffsetDateTime partialBase = partialRoundBase(now);
        var run1 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase));
        var run2 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase.plusMinutes(10)));
        assertThat(run1.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(run2.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(run2.unassignedQty()).isZero();
        assertThat(jdbc.sql("select count(*) from visit where driver_id = ? and status = 'PLANNED'")
                        .param(DRIVER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(4L);

        // Case B: S1 수거 12대(3노드) + S2 배치 5대 + S3 배치 5대 (기사 적재 0대) -> 모두 유지, 미배정 0대
        jdbc.sql("delete from task_assignment_change").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();
        jdbc.sql("delete from truck_target").update();
        jdbc.sql("delete from station_stock_basis").update();
        jdbc.sql("delete from station_status").update();
        jdbc.sql("update driver set normal_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        jdbc.sql("""
                insert into ai_plan(center_id, ai_plan_id, policy_seq, policy_id, policy_version, window_start, window_end, initial_target_until, source, received_at)
                values (:c, 'plan-part-b', 20, 'pol-b', 'v1', :ws, :we, :itu, 'EVENT', :now)
                """)
                .param("c", CENTER_A)
                .param("ws", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("we", now.plusHours(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("itu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("update center_state set current_ai_plan_id = 'plan-part-b', last_policy_seq = 20 where center_id = ?")
                .param(CENTER_A)
                .update();
        jdbc.sql("""
                insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                values (:c, 'plan-part-b', :s1, 2, 6, 18, true, 12),
                       (:c, 'plan-part-b', :s2, 2, 8, 16, true, 5),
                       (:c, 'plan-part-b', :s3, 2, 8, 16, true, 5)
                """)
                .param("c", CENTER_A)
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:s1, :c, 'plan-part-b', 20, 'pol-b', 'COLLECT', 6, :vf, :vu, 'PLAN'),
                       (:s2, :c, 'plan-part-b', 20, 'pol-b', 'DEPLOY', 7, :vf, :vu, 'PLAN'),
                       (:s3, :c, 'plan-part-b', 20, 'pol-b', 'DEPLOY', 7, :vf, :vu, 'PLAN')
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .param("c", CENTER_A)
                .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("vu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 18, :now), (:s2, 2, :now), (:s3, 2, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vb-1', :d1, :s1, :c, 'STATION', :st1, 1, 'PLANNED', 'AUTO', false, :now, 2),
                       ('vb-2', :d1, :s1, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 2),
                       ('vb-3', :d1, :s1, :c, 'STATION', :st3, 3, 'PLANNED', 'AUTO', false, :now, 2)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tb-1', :c, :st1, 'NORMAL_COLLECT', 'vb-1', 'OPEN', 12, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tb-2', :c, :st2, 'NORMAL_DEPLOY', 'vb-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tb-3', :c, :st3, 'NORMAL_DEPLOY', 'vb-3', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .update();

        var runB = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase.plusMinutes(20)));
        assertThat(runB.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(runB.unassignedQty()).isZero();
        assertThat(jdbc.sql("select assigned_qty from visit_task where station_id = ? and status = 'OPEN'")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(12);
        assertThat(jdbc.sql("select count(*) from visit where driver_id = ? and status = 'PLANNED'")
                        .param(DRIVER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(3L);
    }

    @Test
    @DisplayName("F-FOP-09 작업 중 대여소 추가 필요량: WORKING 대여소 필요량이 1대 늘어도 추가 1대만 미배정되고 다음 방문(S2 배치 5대)은 유지된다")
    void extraDemandAtWorkingStationDoesNotCancelSubsequentPlannedVisit() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));

        // S1: 수거 목표 10대, 현재 재고 14대(필요량 4대 = WORKING 잔여 3대 + 추가 1대)
        // S2: 배치 목표 7대, 현재 재고 2대(필요량 5대)
        jdbc.sql("""
                insert into ai_plan(center_id, ai_plan_id, policy_seq, policy_id, policy_version, window_start, window_end, initial_target_until, source, received_at)
                values (:c, 'plan-work-extra', 10, 'pol-w', 'v1', :ws, :we, :itu, 'EVENT', :now)
                """)
                .param("c", CENTER_A)
                .param("ws", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("we", now.plusHours(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("itu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql(
                        "update center_state set current_ai_plan_id = 'plan-work-extra', last_policy_seq = 10 where center_id = ?")
                .param(CENTER_A)
                .update();
        jdbc.sql("""
                insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                values (:c, 'plan-work-extra', :s1, 3, 8, 16, true, 4),
                       (:c, 'plan-work-extra', :s2, 3, 8, 16, true, 5)
                """).param("c", CENTER_A).param("s1", S1).param("s2", S2).update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:s1, :c, 'plan-work-extra', 10, 'pol-w', 'COLLECT', 10, :vf, :vu, 'PLAN'),
                       (:s2, :c, 'plan-work-extra', 10, 'pol-w', 'DEPLOY', 7, :vf, :vu, 'PLAN')
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("c", CENTER_A)
                .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("vu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 14, :now), (:s2, 2, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('vw-extra', :d1, :s1, :c, 'STATION', :st1, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tw-extra', :c, :st1, 'NORMAL_COLLECT', 'vw-extra', 'OPEN', 3, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vp-next', :d1, :s1, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tp-next', :c, :st2, 'NORMAL_DEPLOY', 'vp-next', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st2", S2).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        // S2 배치 5대 방문이 취소되지 않고 PLANNED로 유지됨
        assertThat(jdbc.sql("select status from visit where driver_id = ? and station_id = ? and status = 'PLANNED'")
                        .params(DRIVER_1, S2)
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
        // S1 추가 1대만 미배정으로 기록됨
        assertThat(jdbc.sql(
                                "select assigned_qty from visit_task where station_id = ? and visit_id is null and status = 'OPEN'")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-09 PARTIAL 기존 유효 노선 보존: 앞부분 타 기사 이관·중간 센터 하차·필요량 증가 시 기존 예정 방문이 미배정으로 밀려나지 않는다")
    void partialPreservesExistingValidAssignmentsAcrossTransferCenterUnloadAndDemandGrowth() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));

        String s3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
        String s4 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004";
        insertStation(s3, 37.5695, 126.9810, 20);
        insertStation(s4, 37.5705, 126.9820, 20);

        String driver2 = "drv-j-002";
        String session2 = "sess-j-002";
        insertDriver(driver2, session2, 0, 0, now);

        // Case 1: 빈 트럭 DRIVER_2가 S1·S2 수거 5대씩, S3·S4 배치 5대씩 보유 + 빈 노선 DRIVER_1
        jdbc.sql("update driver set normal_load = 0, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("""
                insert into ai_plan(center_id, ai_plan_id, policy_seq, policy_id, policy_version, window_start, window_end, initial_target_until, source, received_at)
                values (:c, 'plan-guard-1', 10, 'pol-g1', 'v1', :ws, :we, :itu, 'EVENT', :now)
                """)
                .param("c", CENTER_A)
                .param("ws", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("we", now.plusHours(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("itu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql(
                        "update center_state set current_ai_plan_id = 'plan-guard-1', last_policy_seq = 10 where center_id = ?")
                .param(CENTER_A)
                .update();
        for (String st : List.of(S1, S2, s3, s4)) {
            jdbc.sql("""
                    insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                    values (:c, 'plan-guard-1', :s, 2, 8, 16, true, 5)
                    """).param("c", CENTER_A).param("s", st).update();
        }
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:s1, :c, 'plan-guard-1', 10, 'pol-g1', 'COLLECT', 10, :vf, :vu, 'PLAN'),
                       (:s2, :c, 'plan-guard-1', 10, 'pol-g1', 'COLLECT', 10, :vf, :vu, 'PLAN'),
                       (:s3, :c, 'plan-guard-1', 10, 'pol-g1', 'DEPLOY', 7, :vf, :vu, 'PLAN'),
                       (:s4, :c, 'plan-guard-1', 10, 'pol-g1', 'DEPLOY', 7, :vf, :vu, 'PLAN')
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .param("s4", s4)
                .param("c", CENTER_A)
                .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("vu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 15, :now), (:s2, 15, :now), (:s3, 2, :now), (:s4, 2, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .param("s4", s4)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vg1-1', :d2, :s2, :c, 'STATION', :st1, 1, 'PLANNED', 'AUTO', false, :now, 0),
                       ('vg1-2', :d2, :s2, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 0),
                       ('vg1-3', :d2, :s2, :c, 'STATION', :st3, 3, 'PLANNED', 'AUTO', false, :now, 0),
                       ('vg1-4', :d2, :s2, :c, 'STATION', :st4, 4, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d2", driver2)
                .param("s2", session2)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .param("st4", s4)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tg1-1', :c, :st1, 'NORMAL_COLLECT', 'vg1-1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg1-2', :c, :st2, 'NORMAL_COLLECT', 'vg1-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg1-3', :c, :st3, 'NORMAL_DEPLOY', 'vg1-3', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg1-4', :c, :st4, 'NORMAL_DEPLOY', 'vg1-4', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .param("st4", s4)
                .update();

        OffsetDateTime partialBase = partialRoundBase(now);
        var c1Run1 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase));
        var c1Run2 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase.plusMinutes(10)));
        assertThat(c1Run1.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(c1Run2.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(c1Run2.unassignedQty()).isZero();
        assertThat(jdbc.sql("select count(*) from visit where status = 'PLANNED' and place_type = 'STATION'")
                        .query(Long.class)
                        .single())
                .isEqualTo(4L);

        // Case 2: 고장 5대 적재 기사1 + CENTER 하차 + S1~S3 수거 5대씩 -> PARTIAL에서도 S3 유지
        jdbc.sql("delete from task_assignment_change").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(driver2)
                .update();
        jdbc.sql(
                        "update driver_session set status = 'ENDED', ended_at = :now, end_reason = 'DRIVER' where session_id = :s2")
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("s2", session2)
                .update();
        jdbc.sql("update driver set normal_load = 0, broken_load = 5 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("update truck_target set direction = 'COLLECT', target_stock = 10 where station_id in (:s1, :s2, :s3)")
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .update();
        jdbc.sql("update truck_target set direction = 'NONE', target_stock = null where station_id = :s4")
                .param("s4", s4)
                .update();
        jdbc.sql("update station_status set available_count = 15 where station_id in (:s1, :s2, :s3)")
                .param("s1", S1)
                .param("s2", S2)
                .param("s3", s3)
                .update();
        jdbc.sql("update station_status set available_count = 8 where station_id = :s4")
                .param("s4", s4)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vg2-c', :d1, :s1, :c, 'CENTER', null, 1, 'PLANNED', 'AUTO', false, :now, 2),
                       ('vg2-1', :d1, :s1, :c, 'STATION', :st1, 2, 'PLANNED', 'AUTO', false, :now, 2),
                       ('vg2-2', :d1, :s1, :c, 'STATION', :st2, 3, 'PLANNED', 'AUTO', false, :now, 2),
                       ('vg2-3', :d1, :s1, :c, 'STATION', :st3, 4, 'PLANNED', 'AUTO', false, :now, 2)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tg2-c', :c, null, 'CENTER_UNLOAD', 'vg2-c', 'OPEN', 5, 0, 2, null, 'AUTO', 0),
                       ('tg2-1', :c, :st1, 'NORMAL_COLLECT', 'vg2-1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg2-2', :c, :st2, 'NORMAL_COLLECT', 'vg2-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg2-3', :c, :st3, 'NORMAL_COLLECT', 'vg2-3', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .update();

        var c2 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase.plusMinutes(20)));
        assertThat(c2.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(c2.unassignedQty()).isZero();
        assertThat(jdbc.sql(
                                "select count(*) from visit where driver_id = ? and status = 'PLANNED' and place_type = 'STATION'")
                        .param(DRIVER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(3L);

        // Case 3: S1 수거 5->8 증가 시 기존 S1(5)·S2(배치 5)·S3(배치 2) 방문을 유지하고 증가분 3대만 미배정
        jdbc.sql("delete from task_assignment_change").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();
        jdbc.sql("update driver set normal_load = 5, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("update truck_target set direction = 'COLLECT', target_stock = 10 where station_id = :s1")
                .param("s1", S1)
                .update();
        jdbc.sql("update truck_target set direction = 'DEPLOY', target_stock = 7 where station_id = :s2")
                .param("s2", S2)
                .update();
        jdbc.sql("update truck_target set direction = 'DEPLOY', target_stock = 4 where station_id = :s3")
                .param("s3", s3)
                .update();
        jdbc.sql("update station_status set available_count = 18 where station_id = :s1")
                .param("s1", S1)
                .update();
        jdbc.sql("update station_status set available_count = 2 where station_id = :s2")
                .param("s2", S2)
                .update();
        jdbc.sql("update station_status set available_count = 2 where station_id = :s3")
                .param("s3", s3)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vg3-1', :d1, :s1, :c, 'STATION', :st1, 1, 'PLANNED', 'AUTO', false, :now, 3),
                       ('vg3-2', :d1, :s1, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 3),
                       ('vg3-3', :d1, :s1, :c, 'STATION', :st3, 3, 'PLANNED', 'AUTO', false, :now, 3)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tg3-1', :c, :st1, 'NORMAL_COLLECT', 'vg3-1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg3-2', :c, :st2, 'NORMAL_DEPLOY', 'vg3-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tg3-3', :c, :st3, 'NORMAL_DEPLOY', 'vg3-3', 'OPEN', 2, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("st3", s3)
                .update();

        var c3 = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialBase.plusMinutes(30)));
        assertThat(c3.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(jdbc.sql(
                                "select count(*) from visit where driver_id = ? and status = 'PLANNED' and place_type = 'STATION'")
                        .param(DRIVER_1)
                        .query(Long.class)
                        .single())
                .isEqualTo(3L);
        assertThat(jdbc.sql(
                                "select assigned_qty from visit_task where station_id = ? and visit_id is null and status = 'OPEN'")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);

        // 유지된 노선의 eta_at이 판단 시각(now)이 아니라 이동·상하차 누적 시각으로 엄격히 증가하는지 검증
        List<OffsetDateTime> etas = jdbc.sql("""
                select eta_at
                  from visit
                 where driver_id = ?
                   and status = 'PLANNED'
                   and place_type = 'STATION'
                 order by visit_seq
                """)
                .param(DRIVER_1)
                .query((rs, i) -> rs.getObject("eta_at", OffsetDateTime.class))
                .list();
        assertThat(etas).hasSize(3);
        assertThat(etas.get(0)).isAfter(now);
        assertThat(etas.get(1)).isAfter(etas.get(0));
        assertThat(etas.get(2)).isAfter(etas.get(1));
    }

    @Test
    @DisplayName("F-FOP-09 PARTIAL 취소·적재 불가 분리: 빈 트럭의 선행 수거(S1)가 필요량 0이 되면 S1은 즉시 취소되고 실을 수 없는 후행 배치(S2)만 미배정된다")
    void partialCancelsUnneededCollectAndUnassignsInfeasibleDeployOnEmptyTruck() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-cancel-dep", 10L, now);

        jdbc.sql("update driver set normal_load = 0, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        // S1: 수거 필요량 0(목표 NONE), S2: 배치 5대 필요(목표 7, 재고 2)
        jdbc.sql("update truck_target set direction = 'NONE', target_stock = null where station_id = ?")
                .param(S1)
                .update();
        jdbc.sql("update truck_target set direction = 'DEPLOY', target_stock = 7 where station_id = ?")
                .param(S2)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 8, :now), (:s2, 2, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vc-1', :d1, :s1, :c, 'STATION', :st1, 1, 'PLANNED', 'AUTO', false, :now, 0),
                       ('vc-2', :d1, :s1, :c, 'STATION', :st2, 2, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tc-1', :c, :st1, 'NORMAL_COLLECT', 'vc-1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0),
                       ('tc-2', :c, :st2, 'NORMAL_DEPLOY', 'vc-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).param("st2", S2).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        // S1 수거 방문·작업은 CANCELED
        assertThat(jdbc.sql("select status from visit where visit_id = 'vc-1'")
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select status from visit_task where task_id = 'tc-1'")
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        // S2 배치 5대는 미배정으로 전환됨
        assertThat(jdbc.sql(
                                "select assigned_qty from visit_task where station_id = ? and visit_id is null and status = 'OPEN'")
                        .param(S2)
                        .query(Integer.class)
                        .single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-FOP-09 제외 기사 잠금 수량 반영: WORKING 기사가 사전 필터에서 제외되어도 새 필요량(S2 수거 5대)이 빈 기사에게 정상 배정된다")
    void excludedWorkingDriverDoesNotBlockNewDemandAssignmentToIdleDriver() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-excl-new", 10L, now);

        String driver2 = "drv-j-002";
        String session2 = "sess-j-002";
        insertDriver(driver2, session2, 0, 0, now);

        // DRIVER_1: 정상 4대 적재 + S1 배치 5대 WORKING -> 사전 필터 제외
        // S2: 새 수거 5대 필요(재고 15, 목표 10) -> 빈 트럭 DRIVER_2에게 배정되어야 함
        jdbc.sql("update driver set normal_load = 4, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 1, :now), (:s2, 15, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('vew-1', :d1, :s1, :c, 'STATION', :st1, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tew-1', :c, :st1, 'NORMAL_DEPLOY', 'vew-1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(result.unassignedQty()).isZero();
        assertThat(jdbc.sql("""
                select vt.assigned_qty
                  from visit_task vt
                  join visit v on v.visit_id = vt.visit_id
                 where v.driver_id = ?
                   and vt.station_id = ?
                   and vt.work_type = 'NORMAL_COLLECT'
                   and vt.status = 'OPEN'
                """).params(driver2, S2).query(Integer.class).single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName(
            "F-FOP-09 PARTIAL 제외 기사 우선 반영: 정상 기사와 제외 기사가 같은 대여소(S3) 수거 5대씩 보유 중 필요량이 5대로 줄면 정상 기사 배정이 취소돼 총 5대만 유지된다")
    void partialDeductsExcludedDriverBeforePreservingFeasibleDriverRoute() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-excl-shrink", 10L, now);

        // S3는 센터에서 500m 밖(도착 임박 보호 대상 아님)에 배치
        String s3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
        insertStation(s3, 37.5800, 126.9900, 20);
        jdbc.sql("""
                insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                values (:c, 'plan-excl-shrink', :s3, 3, 8, 14, true, 5)
                """).param("c", CENTER_A).param("s3", s3).update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:s3, :c, 'plan-excl-shrink', 10, 'pol-1', 'COLLECT', 10, :vf, :vu, 'PLAN')
                """)
                .param("s3", s3)
                .param("c", CENTER_A)
                .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("vu", now.plusMinutes(10), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        String driver2 = "drv-j-002";
        String session2 = "sess-j-002";
        insertDriver(driver2, session2, 4, 1, now);
        jdbc.sql("update driver set normal_load = 0, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        // S1: 배치 5대(DRIVER_2가 normal=4로 WORKING -> 사전 필터 제외)
        // S3: 최신 수거 필요량 5대(재고 15, 목표 10) -> DRIVER_1과 제외된 DRIVER_2가 각 5대 보유 중
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 1, :now), (:s3, 15, :now)
                """)
                .param("s1", S1)
                .param("s3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        // DRIVER_1: S3 수거 5대 PLANNED
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('ves-d1', :d1, :s1, :c, 'STATION', :st3, 1, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tes-d1', :c, :st3, 'NORMAL_COLLECT', 'ves-d1', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st3", s3).update();
        // DRIVER_2: S1 배치 5대 WORKING(제외) + S3 수거 5대 PLANNED(보존)
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('ves-d2-w', :d2, :s2, :c, 'STATION', :st1, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d2", driver2)
                .param("s2", session2)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tes-d2-w', :c, :st1, 'NORMAL_DEPLOY', 'ves-d2-w', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('ves-d2-p', :d2, :s2, :c, 'STATION', :st3, 2, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d2", driver2)
                .param("s2", session2)
                .param("c", CENTER_A)
                .param("st3", s3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tes-d2-p', :c, :st3, 'NORMAL_COLLECT', 'ves-d2-p', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st3", s3).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        // DRIVER_1의 S3 수거는 취소되고 제외된 DRIVER_2의 5대만 남아 총 5대 유지
        assertThat(jdbc.sql("select status from visit_task where task_id = 'tes-d1'")
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql(
                                "select coalesce(sum(assigned_qty - done_qty), 0) from visit_task where station_id = ? and work_type = 'NORMAL_COLLECT' and status = 'OPEN'")
                        .param(s3)
                        .query(Integer.class)
                        .single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("F-FOP-09 PARTIAL 회수 자전거 위치 이동: 자전거가 S1에서 S2로 옮겨지면 기존 S1 회수 방문이 취소되고 S2 회수가 정상 배정된다")
    void partialRelocatesBrokenRecoveryWhenBikeMovesToAnotherStation() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-bike-move", 10L, now);

        jdbc.sql("update truck_target set direction = 'NONE', target_stock = null where station_id in (:s1, :s2)")
                .param("s1", S1)
                .param("s2", S2)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:s1, 8, :now), (:s2, 8, :now)
                """)
                .param("s1", S1)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        // 기존에는 S1 회수 예정이었으나 최신 현장 현황에서는 자전거가 S2로 이동
        jdbc.sql("""
                insert into recovery_target(bike_no, location_type, station_id, reason, snapshot_at)
                values ('001-990001', 'STATION', :s2, 'INSPECTION', :now)
                """)
                .param("s2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('vbm-1', :d1, :s1, :c, 'STATION', :st1, 1, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('tbm-1', :c, :st1, 'BROKEN_RECOVER', 'vbm-1', 'OPEN', 1, 0, 2, null, 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();
        jdbc.sql("""
                insert into task_bike(task_id, bike_no, status)
                values ('tbm-1', '001-990001', 'PENDING')
                """).update();

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(result.unassignedQty()).isZero();
        // S1 기존 회수는 취소되고 S2에 새로 배정됨
        assertThat(jdbc.sql("select status from visit where visit_id = 'vbm-1'")
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("""
                select count(*)
                  from visit_task vt
                  join task_bike tb on tb.task_id = vt.task_id
                 where vt.station_id = ?
                   and vt.work_type = 'BROKEN_RECOVER'
                   and vt.visit_id is not null
                   and vt.status = 'OPEN'
                   and tb.bike_no = '001-990001'
                   and tb.status = 'PENDING'
                """).param(S2).query(Long.class).single()).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-FOP-09 PARTIAL 우선순위 선점: 새 긴급(우선순위 1) 작업이 생기면 기존 일반(우선순위 3) 헤드 1건을 밀어내고 긴급 작업이 배정된다")
    void partialAllowsUrgentTaskToDisplaceExistingNormalHeadVisit() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        jdbc.sql("update driver set normal_load = 12 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        String sN1 = "st-p1-n1";
        String sN2 = "st-p1-n2";
        String sN3 = "st-p1-n3";
        String sUrg = "st-p1-urg";
        insertStation(sN1, 37.5750, 126.9850, 20);
        insertStation(sN2, 37.5780, 126.9880, 20);
        insertStation(sN3, 37.5810, 126.9910, 20);
        insertStation(sUrg, 37.5760, 126.9860, 20);
        insertPlanForStations("plan-urg-preempt", 10L, now, List.of(sN1, sN2, sN3, sUrg), "DEPLOY", 5);

        // 기존 일반 배치 3건(각 2대, 우선순위 3, 각 1노드) + 새 긴급 배치 1건(재고 0 -> 5대, 우선순위 1, 1노드)
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:n1, 3, :now), (:n2, 3, :now), (:n3, 3, :now), (:urg, 0, :now)
                """)
                .param("n1", sN1)
                .param("n2", sN2)
                .param("n3", sN3)
                .param("urg", sUrg)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        List<String> existingStations = List.of(sN1, sN2, sN3);
        for (int i = 0; i < existingStations.size(); i++) {
            int seq = i + 1;
            String st = existingStations.get(i);
            jdbc.sql("""
                    insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                    values (:vid, :d1, :s1, :c, 'STATION', :st, :seq, 'PLANNED', 'AUTO', false, :eta, 0)
                    """)
                    .param("vid", "vup-" + seq)
                    .param("d1", DRIVER_1)
                    .param("s1", SESSION_1)
                    .param("c", CENTER_A)
                    .param("st", st)
                    .param("seq", seq)
                    .param("eta", now.plusMinutes(10L * seq), Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
            jdbc.sql("""
                    insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                    values (:tid, :c, :st, 'NORMAL_DEPLOY', :vid, 'OPEN', 2, 0, 3, 'AI_TARGET', 'AUTO', 0)
                    """)
                    .param("tid", "tup-" + seq)
                    .param("c", CENTER_A)
                    .param("st", st)
                    .param("vid", "vup-" + seq)
                    .update();
        }

        var result = runCenterJudgment.execute(JudgmentRequest.forDeadline(CENTER_A, partialRoundBase(now)));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        // 새 긴급 작업(5대)은 반드시 배정된다.
        assertThat(jdbc.sql("""
                select coalesce(sum(assigned_qty), 0)
                  from visit_task
                 where station_id = ?
                   and work_type = 'NORMAL_DEPLOY'
                   and visit_id is not null
                   and status = 'OPEN'
                """).param(sUrg).query(Integer.class).single()).isEqualTo(5);
        // 기존 일반 3건 중 2건만 유지되고 밀려난 1건(2대)만 미배정(CAPACITY)으로 남는다.
        assertThat(jdbc.sql("""
                select count(*)
                  from visit_task
                 where station_id in (:n1, :n2, :n3)
                   and work_type = 'NORMAL_DEPLOY'
                   and visit_id is not null
                   and status = 'OPEN'
                """)
                        .param("n1", sN1)
                        .param("n2", sN2)
                        .param("n3", sN3)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
        assertThat(jdbc.sql("""
                select count(*)
                  from visit_task
                 where station_id in (:n1, :n2, :n3)
                   and work_type = 'NORMAL_DEPLOY'
                   and visit_id is null
                   and status = 'OPEN'
                   and unassigned_reason = 'CAPACITY'
                """)
                        .param("n1", sN1)
                        .param("n2", sN2)
                        .param("n3", sN3)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
        assertThat(result.unassignedQty()).isEqualTo(2);
    }

    private static OffsetDateTime partialRoundBase(OffsetDateTime now) {
        // 홀수 시 11:10 KST 기준(+0~+40분 = 11:10~11:50)으로 고정해 짝수 시 정각 FULL 경계에 걸리지 않도록 한다.
        return now.withHour(11).withMinute(10).withSecond(0).withNano(0);
    }

    @Test
    @DisplayName("F-FOP-09 RECALC: 점검 자전거 수거(is_inspection=true) 스캔은 가용 재고에서 차감하지 않아 불필요한 배치 작업이 생기지 않는다")
    void recalcDoesNotDeductInspectionBikeCollectFromAvailableCount() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        insertDepartureTime(LocalTime.of(9, 0));
        insertValidPlanAndTargets("plan-insp", 10L, now);
        // S1: 배치 목표 6대, 사본 재고 6대 -> 점검 자전거 수거 1건(is_inspection=true) 확정 후에도 가용 재고 6대 유지
        jdbc.sql("insert into station_status(station_id, available_count, stock_as_of) values (:s1, 6, :asOf)")
                .param("s1", S1)
                .param("asOf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into scan(
                    scan_id, driver_id, session_id, bike_no, scan_type, status,
                    station_id, load_type, is_inspection, scanned_at, settled_at
                ) values (
                    'scan-insp-1', :d, :sess, '001-880001', 'NORMAL_COLLECT', 'CONFIRMED',
                    :s1, 'BROKEN', true, :ts, :ts
                )
                """)
                .param("d", DRIVER_1)
                .param("sess", SESSION_1)
                .param("s1", S1)
                .param("ts", now.minusMinutes(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("update center_state set recalc_requested_seq = 1, recalc_done_seq = 0 where center_id = ?")
                .param(CENTER_A)
                .update();

        var result = runCenterJudgment.execute(JudgmentRequest.forRecalc(CENTER_A, 1L));
        assertThat(result.outcome()).isEqualTo(JudgmentOutcome.COMPLETED);
        assertThat(jdbc.sql("select count(*) from visit_task where station_id = ? and status = 'OPEN'")
                        .param(S1)
                        .query(Long.class)
                        .single())
                .isZero();
    }

    private void insertPlanForStations(
            String planId, long seq, OffsetDateTime now, List<String> stationIds, String direction, int targetStock) {
        jdbc.sql("""
                insert into ai_plan(
                    center_id, ai_plan_id, policy_seq, policy_id, policy_version,
                    window_start, window_end, initial_target_until, source, received_at
                ) values (:c, :p, :seq, 'pol-s', 'v1', :ws, :we, :itu, 'EVENT', :now)
                """)
                .param("c", CENTER_A)
                .param("p", planId)
                .param("seq", seq)
                .param("ws", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("we", now.plusHours(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("itu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("update center_state set current_ai_plan_id = :p, last_policy_seq = :seq where center_id = :c")
                .param("p", planId)
                .param("seq", seq)
                .param("c", CENTER_A)
                .update();
        for (String st : stationIds) {
            jdbc.sql("""
                    insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied, recommended_qty)
                    values (:c, :p, :s, 2, 8, 16, true, 2)
                    """).param("c", CENTER_A).param("p", planId).param("s", st).update();
            jdbc.sql("""
                    insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                    values (:s, :c, :p, :seq, 'pol-s', :dir, :ts, :vf, :vu, 'PLAN')
                    """)
                    .param("s", st)
                    .param("c", CENTER_A)
                    .param("p", planId)
                    .param("seq", seq)
                    .param("dir", direction)
                    .param("ts", targetStock)
                    .param("vf", now.minusMinutes(5), Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("vu", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
        }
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
