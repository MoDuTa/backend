package com.moduta.fieldops.plan;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.BikeReportInfo;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.CommitCommand;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.CommitStatus;
import com.moduta.fieldops.application.plan.CommitCenterRoutePlan.StationWorkKey;
import com.moduta.fieldops.application.plan.RoutePlanGuard.DroppedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedDriverRoute;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedTask;
import com.moduta.fieldops.application.plan.RoutePlanGuard.ValidatedVisit;
import com.moduta.fieldops.application.port.RouteSolver.PlaceType;
import com.moduta.fieldops.application.port.RouteSolver.TaskWorkType;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-FOP-09 흐름 5, D-FOP-35, EV-FOP-03: 센터 노선 확정 저장·동시성 보호·변경 알림 아웃박스 통합 테스트. */
@IntegrationTest
@SpringBootTest
class CommitCenterRoutePlanIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String S3 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String DRIVER_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String DRIVER_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String SESSION_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632071";
    private static final String SESSION_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632072";

    @Autowired
    CommitCenterRoutePlan commitCenterRoutePlan;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DatabaseTime dbTime;

    @BeforeEach
    void setUp() {
        for (String table : List.of(
                "outbox_event",
                "tenant_snapshot",
                "task_assignment_change",
                "not_found_report",
                "scan",
                "skip_cooldown",
                "task_bike",
                "visit_task",
                "visit",
                "driver_session",
                "driver",
                "center_state",
                "station_copy",
                "center_copy")) {
            jdbc.sql("delete from " + table).update();
        }
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                insert into center_copy(center_id, center_name, address, latitude, longitude, use_status, center_version)
                values (:id, 'A센터', '서울시 중구', 37.5000000, 127.0000000, 'ENABLED', 1)
                """).param("id", CENTER_A).update();
        insertStation(S1, 37.501, 127.0);
        insertStation(S2, 37.502, 127.0);
        insertStation(S3, 37.503, 127.0);
        insertDriver(DRIVER_1, SESSION_1, now);
        insertDriver(DRIVER_2, SESSION_2, now);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 5: 첫 배정(assign_seq=0, 알림 없음) 후 수량·목적지 변경 시 task_assignment_change와 EV-FOP-03 아웃박스를 기록한다")
    void commitsFirstPlanThenRecordsQuantityAndDestinationAlerts() {
        OffsetDateTime eta = dbTime.now().atOffset(KST).plusMinutes(10);

        // 1) 첫 배정: S1 정상 수거 5대 + 고장 회수 1대, S3 미배정(CAPACITY)
        var first = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1),
                Map.of(),
                Map.of(S1, "AI_TARGET", S3, "LEGACY_RULE"),
                Map.of("001-000101", new BikeReportInfo("rpt-1", "브레이크 고장")),
                List.of(new ValidatedDriverRoute(
                        DRIVER_1,
                        List.of(new ValidatedVisit(
                                PlaceType.STATION,
                                S1,
                                eta,
                                false,
                                List.of(
                                        new ValidatedTask("n1", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()),
                                        new ValidatedTask(
                                                "n2", TaskWorkType.BROKEN_RECOVER, 1, 2, List.of("001-000101"))))))),
                List.of(new DroppedTask("d1", S3, TaskWorkType.NORMAL_DEPLOY, 5, 3, "CAPACITY"))));

        assertThat(first.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(first.planVersion()).isEqualTo(1L);
        assertThat(first.assignedVisitCount()).isEqualTo(1);
        assertThat(first.unassignedQty()).isEqualTo(5);
        assertThat(first.alertCount()).isZero();
        assertThat(count("outbox_event")).isZero();
        assertThat(count("task_bike")).isEqualTo(1);

        // 미배정 작업은 ERD 허용 코드(CAPACITY)로 저장됨
        String storedReason = jdbc.sql(
                        "select unassigned_reason from visit_task where station_id = ? and visit_id is null")
                .param(S3)
                .query(String.class)
                .single();
        assertThat(storedReason).isEqualTo("CAPACITY");

        // 2) 수량 변경: S1 정상 수거 5대 -> 8대 (QUANTITY, FOP_QUANTITY_CHANGED 발행), 1회차 S3 미배정은 필요 해소로 CANCELED 정리
        var qtyChanged = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                Map.of(DRIVER_1, SESSION_1),
                Map.of(
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 1),
                Map.of(S1, "AI_TARGET"),
                Map.of(),
                List.of(new ValidatedDriverRoute(
                        DRIVER_1,
                        List.of(new ValidatedVisit(
                                PlaceType.STATION,
                                S1,
                                eta.plusMinutes(2),
                                false,
                                List.of(
                                        new ValidatedTask("n1", TaskWorkType.NORMAL_COLLECT, 8, 3, List.of()),
                                        new ValidatedTask(
                                                "n2", TaskWorkType.BROKEN_RECOVER, 1, 2, List.of("001-000101"))))))),
                List.of()));

        assertThat(qtyChanged.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(qtyChanged.planVersion()).isEqualTo(2L);
        assertThat(qtyChanged.alertCount()).isEqualTo(1);
        assertThat(count("task_assignment_change")).isEqualTo(1);
        assertThat(count("outbox_event")).isEqualTo(1);
        String qtyAlertType = jdbc.sql("select payload->>'alertType' from outbox_event")
                .query(String.class)
                .single();
        assertThat(qtyAlertType).isEqualTo("FOP_QUANTITY_CHANGED");
        String staleS3Status = jdbc.sql("select status from visit_task where station_id = ? and visit_id is null")
                .param(S3)
                .query(String.class)
                .single();
        assertThat(staleS3Status).isEqualTo("CANCELED");

        // 3) 목적지 변경: S1 -> S2 (DESTINATION, FOP_DESTINATION_CHANGED 발행, 기존 task_bike RELEASED)
        var destChanged = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                2L,
                Map.of(DRIVER_1, SESSION_1),
                Map.of(
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 8,
                        new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 1),
                Map.of(S2, "AI_TARGET"),
                Map.of(),
                List.of(new ValidatedDriverRoute(
                        DRIVER_1,
                        List.of(new ValidatedVisit(
                                PlaceType.STATION,
                                S2,
                                eta.plusMinutes(5),
                                false,
                                List.of(new ValidatedTask("n3", TaskWorkType.NORMAL_COLLECT, 5, 1, List.of())))))),
                List.of()));

        assertThat(destChanged.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(destChanged.planVersion()).isEqualTo(3L);
        assertThat(destChanged.alertCount()).isEqualTo(2); // S1 정상 + S1 고장 2건 목적지 변경
        String bikeStatus = jdbc.sql("select status from task_bike where bike_no = '001-000101'")
                .query(String.class)
                .single();
        assertThat(bikeStatus).isEqualTo("RELEASED");
        long destAlertCount = jdbc.sql(
                        "select count(*) from outbox_event where payload->>'alertType' = 'FOP_DESTINATION_CHANGED'")
                .query(Long.class)
                .single();
        assertThat(destAlertCount).isEqualTo(2L);
    }

    @Test
    @DisplayName("F-FOP-09 E3, D-FOP-35: 계획 버전 충돌, WORKING 방문, PROCESSING 스캔, 잔량 P 변동 대여소를 보호한다")
    void protectsVersionConflictWorkingProcessingScanAndChangedPending() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 1) 건너뛰기로 풀린 미배정 작업(COOLDOWN)을 DRIVER_2에게 재배정 시 cause='SKIP' 기록
        jdbc.sql("""
                insert into visit_task(
                    task_id, center_id, station_id, work_type, visit_id, status,
                    assigned_qty, done_qty, priority, applied_rule, origin, assign_seq, unassigned_reason
                )
                values ('t-skip', :center, :station, 'NORMAL_COLLECT', null, 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 1, 'COOLDOWN')
                """).param("center", CENTER_A).param("station", S3).update();

        // DRIVER_1에게 WORKING 방문(S1)과 PROCESSING 스캔이 걸린 PLANNED 방문(S2) 배치
        jdbc.sql("""
                insert into visit(
                    visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at
                )
                values ('v-working', :driver, :session, :center, 'STATION', :station, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("driver", DRIVER_1)
                .param("session", SESSION_1)
                .param("center", CENTER_A)
                .param("station", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        jdbc.sql("""
                insert into visit(
                    visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, is_arrival_protected, eta_at, plan_version
                )
                values ('v-scan-lock', :driver, :session, :center, 'STATION', :station, 2, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("driver", DRIVER_1)
                .param("session", SESSION_1)
                .param("center", CENTER_A)
                .param("station", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        jdbc.sql("""
                insert into scan(
                    scan_id, driver_id, session_id, bike_no, scan_type, status, visit_id, station_id, scanned_at
                )
                values ('scan-1', :driver, :session, '001-000201', 'NORMAL_COLLECT', 'PROCESSING', 'v-scan-lock', :station, :now)
                """)
                .param("driver", DRIVER_1)
                .param("session", SESSION_1)
                .param("station", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        // 잘못된 plan_version(99) -> VERSION_CONFLICT, DB 변경 없음
        var conflict = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                99L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(),
                List.of()));
        assertThat(conflict.status()).isEqualTo(CommitStatus.VERSION_CONFLICT);
        assertThat(conflict.planVersion()).isZero();

        // 정상 버전(0) 커밋: S1(WORKING), S2(PROCESSING 스캔)은 그대로 유지되고, DRIVER_2에게 S3(SKIP 재배정) 배정
        var committed = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 99), // P 불일치 -> S1 보존 목록 포함
                Map.of(S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(DRIVER_1, List.of()),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S3,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "n-skip", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of()));

        assertThat(committed.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(committed.preservedStations()).contains(S1);
        assertThat(jdbc.sql("select status from visit where visit_id = 'v-working'")
                        .query(String.class)
                        .single())
                .isEqualTo("WORKING");
        assertThat(jdbc.sql("select status from visit where visit_id = 'v-scan-lock'")
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
        String skipCause = jdbc.sql("select cause from task_assignment_change where task_id = 't-skip'")
                .query(String.class)
                .single();
        assertThat(skipCause).isEqualTo("SKIP");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 5: 기사 간 고장 자전거 인계, 자전거 목록 축소 RELEASED, 세션 종료·지자체 비활성 차단을 검증한다")
    void handlesBrokenBikeHandoffShrinkageEndedSessionAndTenantStatus() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 1) DRIVER_2가 S1 고장 회수 2대(001-000301, 001-000302) 배정
        var round1 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(),
                Map.of(),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(DRIVER_1, List.of()),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S1,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "b-init",
                                                TaskWorkType.BROKEN_RECOVER,
                                                2,
                                                2,
                                                List.of("001-000301", "001-000302"))))))),
                List.of()));
        assertThat(round1.status()).isEqualTo(CommitStatus.COMMITTED);

        // 2) 루프 순서 역전(DRIVER_1 먼저, DRIVER_2 뒤): 001-000301을 DRIVER_1로 인계하고 001-000302는 축소 제거
        var round2 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 2),
                Map.of(),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S1,
                                        now.plusMinutes(10),
                                        false,
                                        List.of(new ValidatedTask(
                                                "b-handoff",
                                                TaskWorkType.BROKEN_RECOVER,
                                                1,
                                                2,
                                                List.of("001-000301")))))),
                        new ValidatedDriverRoute(DRIVER_2, List.of())),
                List.of()));
        assertThat(round2.status()).isEqualTo(CommitStatus.COMMITTED);
        long pending301 = jdbc.sql("select count(*) from task_bike where bike_no = '001-000301' and status = 'PENDING'")
                .query(Long.class)
                .single();
        long pending302 = jdbc.sql("select count(*) from task_bike where bike_no = '001-000302' and status = 'PENDING'")
                .query(Long.class)
                .single();
        assertThat(pending301).isEqualTo(1L);
        assertThat(pending302).isZero();

        // 3) 계산 중 DRIVER_2 세션 종료 -> DRIVER_2에게 고아 PLANNED 방문을 생성하지 않음
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_2)
                .update();
        var round3 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                2L,
                Map.of(DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 1),
                Map.of(),
                Map.of(),
                List.of(new ValidatedDriverRoute(
                        DRIVER_2,
                        List.of(new ValidatedVisit(
                                PlaceType.STATION,
                                S2,
                                now.plusMinutes(15),
                                false,
                                List.of(new ValidatedTask("n-ended", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of()));
        assertThat(round3.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(round3.assignedVisitCount()).isZero();

        // 4) 지자체 운영 종료(ENDED) 상태 -> TENANT_NOT_OPERATING 반환, plan_version 미변경
        jdbc.sql("""
                insert into tenant_snapshot(
                    singleton_id, current_status, applied_no, applied_at, latest_change_no, history_checked_no
                )
                values (1, 'ENDED', 1, :now, 1, 1)
                on conflict (singleton_id) do update set current_status = 'ENDED'
                """).param("now", now, Types.TIMESTAMP_WITH_TIMEZONE).update();
        var blocked = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A, 3L, Map.of(DRIVER_1, SESSION_1), Map.of(), Map.of(), Map.of(), List.of(), List.of()));
        assertThat(blocked.status()).isEqualTo(CommitStatus.TENANT_NOT_OPERATING);
        assertThat(blocked.planVersion()).isEqualTo(3L);
    }

    @Test
    @DisplayName(
            "F-FOP-09, ERD 3.9·3.17, D-FOP-37: 보존 방문 순서 유지, 기사 간 task_id 유지·동일 assign_seq, 재사용 방문 자전거 이동·RELEASED 재활성화, recalc_done_seq를 검증한다")
    void verifiesPreservedOrderTaskIdTransferBikeReactivationAndRecalcDoneSeq() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        OffsetDateTime scheduledDep = now.plusMinutes(20);
        jdbc.sql("update driver_session set scheduled_departure_at = :dep where session_id = :sid")
                .param("dep", scheduledDep, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("sid", SESSION_1)
                .update();
        jdbc.sql("insert into center_state(center_id, recalc_requested_seq) values (:center, 10)")
                .param("center", CENTER_A)
                .update();

        // 1) 초기 배치: DRIVER_1 [S2(1), S3(2), S1(3, 고장 Z)], DRIVER_2 [S2(1, 고장 X·Y), S1(2, 수거 5)]
        var r1 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                5L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(),
                Map.of(S1, "AI_TARGET", S2, "AI_TARGET", S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                scheduledDep.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d1-s2", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S3,
                                                scheduledDep.plusMinutes(10),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d1-s3", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S1,
                                                scheduledDep.plusMinutes(15),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d1-s1",
                                                        TaskWorkType.BROKEN_RECOVER,
                                                        1,
                                                        2,
                                                        List.of("001-000403"))))),
                                scheduledDep),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                now.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d2-s2",
                                                        TaskWorkType.BROKEN_RECOVER,
                                                        2,
                                                        2,
                                                        List.of("001-000401", "001-000402")))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S1,
                                                now.plusMinutes(12),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d2-s1", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of()));
        assertThat(r1.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(jdbc.sql("select recalc_done_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(5L);
        assertThat(jdbc.sql("select last_plan_departure_at from driver_session where session_id = ?")
                        .param(SESSION_1)
                        .query(OffsetDateTime.class)
                        .single()
                        .toInstant())
                .isEqualTo(scheduledDep.toInstant());

        String originalS1CollectTaskId = jdbc.sql(
                        "select task_id from visit_task where station_id = ? and work_type = 'NORMAL_COLLECT' and status = 'OPEN'")
                .param(S1)
                .query(String.class)
                .single();

        // 2) 보존 방문 순서 검증: S3만 잔량 P 불일치로 보존되어도 DRIVER_1 순서는 S2(1), S3(2), S1(3) 유지
        //    + 재사용 방문 간 자전거 이동: DRIVER_2 [401, 402] -> [402], DRIVER_1 S1 [403] -> [403, 401]
        //    + 기사 간 작업 이동: S1 수거 5대를 DRIVER_2 -> DRIVER_1로 옮기면 동일 task_id·동일 assign_seq로 RELEASE+ASSIGN
        var r2 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                8L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(
                        new StationWorkKey(S2, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S3, TaskWorkType.NORMAL_COLLECT), 99, // P 불일치 -> S3 보존
                        new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 1,
                        new StationWorkKey(S2, TaskWorkType.BROKEN_RECOVER), 2,
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 5),
                Map.of(S1, "AI_TARGET", S2, "AI_TARGET", S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                now.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d1-s2", TaskWorkType.NORMAL_COLLECT, 3, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S3,
                                                now.plusMinutes(10),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "d1-s3", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S1,
                                                now.plusMinutes(15),
                                                false,
                                                List.of(
                                                        new ValidatedTask(
                                                                "d1-s1-b",
                                                                TaskWorkType.BROKEN_RECOVER,
                                                                2,
                                                                2,
                                                                List.of("001-000403", "001-000401")),
                                                        new ValidatedTask(
                                                                "d1-s1-c",
                                                                TaskWorkType.NORMAL_COLLECT,
                                                                5,
                                                                3,
                                                                List.of()))))),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S2,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d2-s2", TaskWorkType.BROKEN_RECOVER, 1, 2, List.of("001-000402"))))))),
                List.of()));
        assertThat(r2.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(r2.preservedStations()).contains(S3);

        // DRIVER_1 방문 순서가 S2(1) -> S3(2) -> S1(3)으로 유지됨
        List<String> d1Order = jdbc.sql(
                        "select station_id from visit where driver_id = ? and status = 'PLANNED' order by visit_seq")
                .param(DRIVER_1)
                .query(String.class)
                .list();
        assertThat(d1Order).containsExactly(S2, S3, S1);

        // 001-000401이 DRIVER_1의 S1 작업에 PENDING으로 정상 인계됨
        assertThat(jdbc.sql("select count(*) from task_bike where bike_no = '001-000401' and status = 'PENDING'")
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);

        // 기사 간 재배정: S1 수거 task_id가 그대로 유지되고 동일 assign_seq=1로 DRIVER_2(RELEASE) + DRIVER_1(ASSIGN) 기록
        String movedTaskId = jdbc.sql(
                        "select task_id from visit_task where station_id = ? and work_type = 'NORMAL_COLLECT' and status = 'OPEN'")
                .param(S1)
                .query(String.class)
                .single();
        assertThat(movedTaskId).isEqualTo(originalS1CollectTaskId);
        List<String> transferChanges = jdbc.sql(
                        "select driver_id || ':' || change_type || ':' || assign_seq from task_assignment_change where task_id = ? order by driver_id")
                .param(originalS1CollectTaskId)
                .query(String.class)
                .list();
        assertThat(transferChanges).containsExactlyInAnyOrder(DRIVER_2 + ":RELEASE:1", DRIVER_1 + ":ASSIGN:1");

        // 3) RELEASED 재활성화 검증: DRIVER_2 S2 [402] -> [401, 402]로 복귀(DRIVER_1에서 401 제거) 시 401이 다시 PENDING으로 복원
        var r3 = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                2L,
                9L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(
                        new StationWorkKey(S2, TaskWorkType.NORMAL_COLLECT), 3,
                        new StationWorkKey(S3, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S1, TaskWorkType.BROKEN_RECOVER), 2,
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S2, TaskWorkType.BROKEN_RECOVER), 1),
                Map.of(S1, "AI_TARGET", S2, "AI_TARGET", S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S1,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d1-s1-b",
                                                TaskWorkType.BROKEN_RECOVER,
                                                1,
                                                2,
                                                List.of("001-000403")))))),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S2,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d2-s2",
                                                TaskWorkType.BROKEN_RECOVER,
                                                2,
                                                2,
                                                List.of("001-000401", "001-000402"))))))),
                List.of()));
        assertThat(r3.status()).isEqualTo(CommitStatus.COMMITTED);
        long d2PendingBikes =
                jdbc.sql("""
                select count(*)
                  from task_bike tb
                  join visit_task vt on vt.task_id = tb.task_id
                  join visit v on v.visit_id = vt.visit_id
                 where v.driver_id = ?
                   and v.station_id = ?
                   and tb.status = 'PENDING'
                """).param(DRIVER_2).param(S2).query(Long.class).single();
        assertThat(d2PendingBikes).isEqualTo(2L);
    }

    @Test
    @DisplayName("F-FOP-09: 재사용 방문에서 빠진 작업의 task_id·자전거 인계, 완료/작업 중 방문 뒤 visit_seq 순서 유지, 건너뛴 기사 고정점 전파를 검증한다")
    void verifiesReusedVisitTaskTransferCompletedVisitOrderAndFixedPointSkipPropagation() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 1) 재사용 방문에서 작업 유형 하나(BROKEN_RECOVER)만 타 기사로 이동할 때 task_id·assign_seq·PENDING 자전거 유지
        var init = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(),
                Map.of(S2, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(DRIVER_1, List.of()),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S2,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(
                                                new ValidatedTask("d2-c", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()),
                                                new ValidatedTask(
                                                        "d2-b",
                                                        TaskWorkType.BROKEN_RECOVER,
                                                        1,
                                                        2,
                                                        List.of("001-000501"))))))),
                List.of()));
        assertThat(init.status()).isEqualTo(CommitStatus.COMMITTED);
        String originalBrokenTaskId = jdbc.sql(
                        "select task_id from visit_task where station_id = ? and work_type = 'BROKEN_RECOVER' and status = 'OPEN'")
                .param(S2)
                .query(String.class)
                .single();

        var handoff = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(
                        new StationWorkKey(S2, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S2, TaskWorkType.BROKEN_RECOVER), 1),
                Map.of(S2, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S2,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d1-b", TaskWorkType.BROKEN_RECOVER, 1, 2, List.of("001-000501")))))),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S2,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d2-c", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of()));
        assertThat(handoff.status()).isEqualTo(CommitStatus.COMMITTED);
        String movedBrokenTaskId = jdbc.sql(
                        "select task_id from visit_task where station_id = ? and work_type = 'BROKEN_RECOVER' and status = 'OPEN'")
                .param(S2)
                .query(String.class)
                .single();
        assertThat(movedBrokenTaskId).isEqualTo(originalBrokenTaskId);
        assertThat(jdbc.sql(
                                "select count(*) from task_bike where task_id = ? and bike_no = '001-000501' and status = 'PENDING'")
                        .param(originalBrokenTaskId)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
        List<String> changes = jdbc.sql(
                        "select driver_id || ':' || change_type || ':' || assign_seq from task_assignment_change where task_id = ?")
                .param(originalBrokenTaskId)
                .query(String.class)
                .list();
        assertThat(changes).containsExactlyInAnyOrder(DRIVER_2 + ":RELEASE:1", DRIVER_1 + ":ASSIGN:1");

        // 2) 완료 방문이 있을 때 보존 방문 상대 순서 유지 + WORKING(seq=3) 뒤 다음 방문 seq=4
        jdbc.sql("delete from task_assignment_change").update();
        jdbc.sql("delete from task_bike").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();

        // DRIVER_1: S2(1, DONE), S3(2, MANUAL PLANNED), S1(3, AUTO PLANNED)
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, closed_at)
                values ('v-done', :d1, :s1, :c, 'STATION', :st2, 1, 'DONE', 'AUTO', false, :now, 2, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-manual', :d1, :s1, :c, 'STATION', :st3, 2, 'PLANNED', 'MANUAL', false, :now, 2)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st3", S3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-auto', :d1, :s1, :c, 'STATION', :st1, 3, 'PLANNED', 'AUTO', false, :now, 2)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        // DRIVER_2: WORKING at S2 with visit_seq = 3 (앞 2곳 완료 가정)
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('v-work-3', :d2, :s2, :c, 'STATION', :st2, 3, 'WORKING', 'AUTO', true, :now, 2, :now)
                """)
                .param("d2", DRIVER_2)
                .param("s2", SESSION_2)
                .param("c", CENTER_A)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        var orderCheck = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                2L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(),
                Map.of(S1, "AI_TARGET", S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S1,
                                        now.plusMinutes(10),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d1-s1", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))))),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S3,
                                        now.plusMinutes(10),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d2-s3", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of()));
        assertThat(orderCheck.status()).isEqualTo(CommitStatus.COMMITTED);
        List<String> d1AfterDone = jdbc.sql(
                        "select station_id from visit where driver_id = ? and status = 'PLANNED' order by visit_seq")
                .param(DRIVER_1)
                .query(String.class)
                .list();
        assertThat(d1AfterDone).containsExactly(S3, S1);
        int d2NextSeq = jdbc.sql("select visit_seq from visit where driver_id = ? and status = 'PLANNED'")
                .param(DRIVER_2)
                .query(Integer.class)
                .single();
        assertThat(d2NextSeq).isEqualTo(4);

        // 3) 건너뛴 기사의 기존 대여소를 preservedStations로 고정점 전파해 타 기사 중복 배정 방지
        //    DRIVER_1의 수동 방문(S3)을 정리하고, 기존 배정이 전혀 없는 신규 대여소 S4의 droppedTasks는 정상 저장됨을 검증
        String s4 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004";
        insertStation(s4, 37.504, 127.0);
        jdbc.sql("delete from visit where visit_id = 'v-manual'").update();
        var swapBlocked = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                3L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 5,
                        new StationWorkKey(S3, TaskWorkType.NORMAL_COLLECT), 99), // S3 P 불일치
                Map.of(S1, "AI_TARGET", S3, "AI_TARGET", s4, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S3,
                                                now.plusMinutes(10),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "swap-d1", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                s4,
                                                now.plusMinutes(15),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "new-s4", TaskWorkType.NORMAL_DEPLOY, 5, 3, List.of()))))),
                        new ValidatedDriverRoute(
                                DRIVER_2,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S1,
                                        now.plusMinutes(10),
                                        false,
                                        List.of(new ValidatedTask(
                                                "swap-d2", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of())))))),
                List.of(new DroppedTask("drop-s4", s4, TaskWorkType.NORMAL_DEPLOY, 5, 3, "CAPACITY"))));
        assertThat(swapBlocked.status()).isEqualTo(CommitStatus.COMMITTED);
        assertThat(swapBlocked.preservedStations()).contains(S1, S3).doesNotContain(s4);
        // 기존 droppedTasks(5) + 건너뛴 DRIVER_1의 신규 대여소 s4 작업(5)이 CAPACITY 미배정으로 전환되어 총 10대
        assertThat(swapBlocked.unassignedQty()).isEqualTo(10);
        long openS1Tasks = jdbc.sql(
                        "select count(*) from visit_task where station_id = ? and status = 'OPEN' and visit_id is not null")
                .param(S1)
                .query(Long.class)
                .single();
        assertThat(openS1Tasks).isEqualTo(1L); // D1과 D2에 중복 배정되지 않음
        assertThat(jdbc.sql(
                                "select unassigned_reason from visit_task where station_id = ? and visit_id is null and status = 'OPEN'")
                        .param(s4)
                        .query(String.class)
                        .single())
                .isEqualTo("CAPACITY"); // 기존 배정이 없던 S4의 미배정은 정상 저장됨
    }

    @Test
    @DisplayName(
            "F-FOP-09, ERD 3.17, D-FOP-35: 보류 기사 새 노선의 기존 미배정(COOLDOWN) 유지, 세션 종료 시 타 기사 작업 보존, 전부 신규 대여소일 때 보존 방문 선두 유지를 검증한다")
    void preservesCooldownTaskOnSkippedDriverEndedSessionTransferAndFrontOrderForAllNewVisits() {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        String s4 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632004";
        insertStation(s4, 37.504, 127.0);

        // 1) S4에 건너뛰기 뒤 미배정(COOLDOWN) 작업, DRIVER_1에 S3(PROCESSING 스캔) + S1, DRIVER_2에 S2(5대)
        jdbc.sql("""
                insert into visit_task(
                    task_id, center_id, station_id, work_type, visit_id, status,
                    assigned_qty, done_qty, priority, applied_rule, origin, assign_seq, unassigned_reason
                )
                values ('t-skip-s4', :c, :s4, 'NORMAL_COLLECT', null, 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 1, 'COOLDOWN')
                """).param("c", CENTER_A).param("s4", s4).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-d1-s3', :d1, :s1, :c, 'STATION', :st3, 1, 'PLANNED', 'AUTO', false, :now, 0),
                       ('v-d1-s1', :d1, :s1, :c, 'STATION', :st1, 2, 'PLANNED', 'AUTO', false, :now, 0),
                       ('v-d2-s2', :d2, :s2, :c, 'STATION', :st2, 1, 'PLANNED', 'AUTO', false, :now, 0)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("d2", DRIVER_2)
                .param("s2", SESSION_2)
                .param("c", CENTER_A)
                .param("st3", S3)
                .param("st1", S1)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-d2-s2', :c, :st2, 'NORMAL_COLLECT', 'v-d2-s2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st2", S2).update();
        jdbc.sql("""
                insert into scan(scan_id, driver_id, session_id, bike_no, scan_type, status, visit_id, station_id, scanned_at)
                values ('scan-proc-s3', :d1, :s1, '001-000601', 'NORMAL_COLLECT', 'PROCESSING', 'v-d1-s3', :st3, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("st3", S3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        // Case A: 새 노선이 모두 신규 대여소([S2, S4])일 때 PROCESSING 스캔이 걸린 보존 방문 S3가 맨 앞([S3, S2, S4])에 유지됨
        var allNew = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S2, TaskWorkType.NORMAL_COLLECT), 5),
                Map.of(S2, "AI_TARGET", s4, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                now.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "n-s2", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                s4,
                                                now.plusMinutes(10),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "n-s4", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))))),
                        new ValidatedDriverRoute(DRIVER_2, List.of())),
                List.of()));
        assertThat(allNew.status()).isEqualTo(CommitStatus.COMMITTED);
        List<String> d1Order = jdbc.sql(
                        "select station_id from visit where driver_id = ? and status = 'PLANNED' order by visit_seq")
                .param(DRIVER_1)
                .query(String.class)
                .list();
        assertThat(d1Order).containsExactly(S3, S2, s4);

        // Case B: S4를 다시 COOLDOWN 미배정으로 두고, DRIVER_2가 S2를 맡은 상태에서 DRIVER_1 세션 종료 + 새 계획이 S2·S4를 DRIVER_1에 배정
        jdbc.sql("delete from scan").update();
        jdbc.sql("delete from task_assignment_change").update();
        jdbc.sql("delete from visit_task").update();
        jdbc.sql("delete from visit").update();
        jdbc.sql("""
                insert into visit_task(
                    task_id, center_id, station_id, work_type, visit_id, status,
                    assigned_qty, done_qty, priority, applied_rule, origin, assign_seq, unassigned_reason
                )
                values ('t-skip-s4-2', :c, :s4, 'NORMAL_COLLECT', null, 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 1, 'COOLDOWN')
                """).param("c", CENTER_A).param("s4", s4).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-d2-s2-2', :d2, :s2, :c, 'STATION', :st2, 1, 'PLANNED', 'AUTO', false, :now, 1)
                """)
                .param("d2", DRIVER_2)
                .param("s2", SESSION_2)
                .param("c", CENTER_A)
                .param("st2", S2)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-d2-s2-2', :c, :st2, 'NORMAL_COLLECT', 'v-d2-s2-2', 'OPEN', 5, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st2", S2).update();
        // 계산 중 DRIVER_1 세션 종료
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_1)
                .update();

        var endedTransfer = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S2, TaskWorkType.NORMAL_COLLECT), 5),
                Map.of(S2, "AI_TARGET", s4, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                now.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "mv-s2", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                s4,
                                                now.plusMinutes(10),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "mv-s4", TaskWorkType.NORMAL_COLLECT, 5, 3, List.of()))))),
                        new ValidatedDriverRoute(DRIVER_2, List.of())),
                List.of()));
        assertThat(endedTransfer.status()).isEqualTo(CommitStatus.COMMITTED);
        // DRIVER_1 세션 종료로 건너뛰었으므로:
        // 1) S4의 COOLDOWN 미배정 작업은 취소되지 않고 OPEN으로 유지됨
        assertThat(jdbc.sql("select status from visit_task where task_id = 't-skip-s4-2'")
                        .query(String.class)
                        .single())
                .isEqualTo("OPEN");
        // 2) DRIVER_2의 S2 작업도 취소되지 않고 그대로 유지됨
        assertThat(jdbc.sql("select status from visit where visit_id = 'v-d2-s2-2'")
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
        assertThat(jdbc.sql("select status from visit_task where task_id = 't-d2-s2-2'")
                        .query(String.class)
                        .single())
                .isEqualTo("OPEN");
    }

    @Test
    @DisplayName("F-FOP-09: 보존 방문 적재 초과 시 기사 덮어쓰기를 건너뛰고, 건너뛴 기사의 신규 작업은 CAPACITY 미배정으로 전환하며 충돌 대여소 잔여량은 차감한다")
    void verifiesPreservedLoadRevalidationSkippedNewTaskConversionAndConflictPendingDeduction() {
        OffsetDateTime now = dbTime.now().atOffset(KST);

        // 1) DRIVER_1: 현재 적재 12대 + WORKING 방문(S1, 수거 3대 -> 완료 후 15대 만차) 상태에서
        //    새 노선이 S2 수거 2대를 추가하면 총 17대로 15대 초과 -> DRIVER_1 덮어쓰기 건너뜀
        //    건너뛴 DRIVER_1의 신규 대여소 S2(기존 배정 없음)는 CAPACITY 미배정으로 전환되어 유실되지 않음
        jdbc.sql("update driver set normal_load = 12 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values ('v-load-w1', :d1, :s1, :c, 'STATION', :st1, 1, 'WORKING', 'AUTO', true, :now, 0, :now)
                """)
                .param("d1", DRIVER_1)
                .param("s1", SESSION_1)
                .param("c", CENTER_A)
                .param("st1", S1)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-load-w1', :c, :st1, 'NORMAL_COLLECT', 'v-load-w1', 'OPEN', 3, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st1", S1).update();

        // DRIVER_2는 S3(기존 배정 3대 유지 중)에 대해 routeConflictStations 전파를 유발하고 droppedTasks에 5대가 함께 들어온 상황 시뮬레이션
        // -> DRIVER_2가 S2(충돌 대여소)를 신규 정차하려 해서 건너뛰면 S3는 preservedStations에 들어가지만,
        //    S3가 아닌 신규 충돌 대여소 S2의 경우 기존 배정 0대이므로 CAPACITY 2대로 전환됨.
        var res = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                0L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 3),
                Map.of(S1, "AI_TARGET", S2, "AI_TARGET", S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S1,
                                                now,
                                                true,
                                                List.of(new ValidatedTask(
                                                        "w1", TaskWorkType.NORMAL_COLLECT, 3, 3, List.of()))),
                                        new ValidatedVisit(
                                                PlaceType.STATION,
                                                S2,
                                                now.plusMinutes(5),
                                                false,
                                                List.of(new ValidatedTask(
                                                        "new-s2", TaskWorkType.NORMAL_COLLECT, 2, 3, List.of()))))),
                        new ValidatedDriverRoute(DRIVER_2, List.of())),
                List.of()));

        assertThat(res.status()).isEqualTo(CommitStatus.COMMITTED);
        // DRIVER_1에게 S2 방문이 추가되지 않았음
        assertThat(jdbc.sql("select count(*) from visit where driver_id = ? and station_id = ? and status = 'PLANNED'")
                        .params(DRIVER_1, S2)
                        .query(Long.class)
                        .single())
                .isZero();
        // 건너뛴 DRIVER_1의 신규 S2 수거 2대는 CAPACITY 미배정으로 보존됨
        var unassignedS2 = jdbc.sql("""
                select assigned_qty, unassigned_reason
                  from visit_task
                 where station_id = ?
                   and work_type = 'NORMAL_COLLECT'
                   and visit_id is null
                   and status = 'OPEN'
                """)
                .param(S2)
                .query((rs, i) -> rs.getInt("assigned_qty") + ":" + rs.getString("unassigned_reason"))
                .single();
        assertThat(unassignedS2).isEqualTo("2:CAPACITY");

        // 2) routeConflictStations(종료 세션 기사의 신규 노선 경유)에 보존된 AUTO PLANNED 잔여량(3대)이 남아 있고
        //    droppedTasks(5대) + 건너뛴 기사의 신규 배정(2대)이 합산되면 보존된 AUTO PLANNED 3대만 차감해 4대 미배정 저장
        //    (MANUAL 보존분은 RunCenterJudgment 후보 생성 시 이미 차감되므로 이중 차감하지 않음)
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_1)
                .update();
        jdbc.sql(
                        "update driver_session set status = 'ENDED', ended_at = :now, end_reason = 'DRIVER' where session_id = :s1")
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("s1", SESSION_1)
                .update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id, visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values ('v-d2-s3', :d2, :s2, :c, 'STATION', :st3, 1, 'PLANNED', 'AUTO', false, :now, 1)
                """)
                .param("d2", DRIVER_2)
                .param("s2", SESSION_2)
                .param("c", CENTER_A)
                .param("st3", S3)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin, assign_seq)
                values ('t-d2-s3', :c, :st3, 'NORMAL_DEPLOY', 'v-d2-s3', 'OPEN', 3, 0, 3, 'AI_TARGET', 'AUTO', 0)
                """).param("c", CENTER_A).param("st3", S3).update();

        var dedRes = commitCenterRoutePlan.execute(new CommitCommand(
                CENTER_A,
                1L,
                Map.of(DRIVER_1, SESSION_1, DRIVER_2, SESSION_2),
                Map.of(
                        new StationWorkKey(S1, TaskWorkType.NORMAL_COLLECT), 3,
                        new StationWorkKey(S3, TaskWorkType.NORMAL_DEPLOY), 3),
                Map.of(S3, "AI_TARGET"),
                Map.of(),
                List.of(
                        // 종료된 DRIVER_1 노선에 S3가 포함 -> S3는 routeConflictStations(preservedStations에는 없음)
                        new ValidatedDriverRoute(
                                DRIVER_1,
                                List.of(new ValidatedVisit(
                                        PlaceType.STATION,
                                        S3,
                                        now.plusMinutes(5),
                                        false,
                                        List.of(new ValidatedTask(
                                                "d1-s3", TaskWorkType.NORMAL_DEPLOY, 2, 3, List.of()))))),
                        new ValidatedDriverRoute(DRIVER_2, List.of())),
                List.of(new DroppedTask("drop-s3", S3, TaskWorkType.NORMAL_DEPLOY, 5, 3, "CAPACITY"))));
        assertThat(dedRes.status()).isEqualTo(CommitStatus.COMMITTED);
        Integer deductedUnassigned =
                jdbc.sql("""
                select assigned_qty
                  from visit_task
                 where station_id = ?
                   and work_type = 'NORMAL_DEPLOY'
                   and visit_id is null
                   and status = 'OPEN'
                """).param(S3).query(Integer.class).single();
        // droppedTasks(5) + 건너뛴 DRIVER_1(2) - 보존된 AUTO PLANNED 잔여량(3) = 4대
        assertThat(deductedUnassigned).isEqualTo(4);
    }

    private void insertStation(String stationId, double lat, double lon) {
        jdbc.sql("""
                insert into station_copy(
                    station_id, district_code, admin_dong_code, latitude, longitude,
                    rack_count, status, station_version, center_id
                )
                values (:id, '11140', '1114055000', :lat, :lon, 20, 'OPERATING', 1, :center)
                """)
                .param("id", stationId)
                .param("lat", lat)
                .param("lon", lon)
                .param("center", CENTER_A)
                .update();
    }

    private void insertDriver(String driverId, String sessionId, OffsetDateTime now) {
        jdbc.sql("""
                insert into driver(driver_id, driver_name, account_status, account_version, center_id, active_session_id)
                values (:id, '테스트기사', 'ACTIVE', 1, :center, :session)
                """)
                .param("id", driverId)
                .param("center", CENTER_A)
                .param("session", sessionId)
                .update();
        jdbc.sql("""
                insert into driver_session(session_id, driver_id, center_id, status, started_at)
                values (:session, :driver, :center, 'ACTIVE', :now)
                """)
                .param("session", sessionId)
                .param("driver", driverId)
                .param("center", CENTER_A)
                .param("now", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }
}
