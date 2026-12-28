package com.moduta.fieldops.api;

import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.DRIVER;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.fieldops.application.copy.ReconcileTenantSnapshot;
import com.moduta.fieldops.infra.client.TenantHttpClient;
import com.moduta.fieldops.infra.event.consume.ReferenceChangeHandler;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-05 배송기사 홈·업무 세션, F-FOP-13 운행 현황, F-FOP-11 지자체 사본 통합·동시성 검증. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
@Import(DriverSessionAndOperationStatusIntegrationTest.ClockConfig.class)
class DriverSessionAndOperationStatusIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        MovableClock testClock() {
            return MovableClock.at("2026-12-27T10:00:00");
        }
    }

    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String CENTER_B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";
    private static final String MISSING_CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632099";
    private static final String DRIVER_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String DRIVER_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String DRIVER_3 = "0193d4e7-1da0-7fa4-a501-f4c7b1632063";
    private static final String ADMIN_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632053";
    private static final String STATION_1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String STATION_2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String STATION_PAUSED = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String VISIT_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632071";
    private static final String VISIT_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632072";
    private static final String VISIT_OUTSIDE = "0193d4e7-1da0-7fa4-a501-f4c7b1632073";
    private static final String TASK_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632081";
    private static final String TASK_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632082";
    private static final String TASK_3 = "0193d4e7-1da0-7fa4-a501-f4c7b1632083";
    private static final String TASK_4 = "0193d4e7-1da0-7fa4-a501-f4c7b1632084";
    private static final String TASK_OUTSIDE = "0193d4e7-1da0-7fa4-a501-f4c7b1632085";
    private static final String TASK_UNASSIGNED = "0193d4e7-1da0-7fa4-a501-f4c7b1632086";
    private static final String SESSION_MISSING = "0193d4e7-1da0-7fa4-a501-f4c7b1632199";
    private static final ZoneId SEOUL_ZONE = ZoneId.of("Asia/Seoul");

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime dbTime;

    @Autowired
    MovableClock clock;

    @Autowired
    ReferenceChangeHandler events;

    @Autowired
    ReconcileTenantSnapshot reconcileTenant;

    @MockitoBean
    TenantHttpClient tenantClient;

    static TrustedRequests driver(String driverId) {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(DRIVER, driverId)
                .userTenant(SEOUL);
    }

    static TrustedRequests prediction() {
        return TrustedRequests.fromService(ServiceModule.PREDICTION, SEOUL);
    }

    @BeforeEach
    void prepare() {
        clock.moveTo(ZonedDateTime.parse("2026-12-27T10:00:00+09:00"));
        for (String table : List.of(
                "outbox_event",
                "scan",
                "intake",
                "not_found_report",
                "task_assignment_change",
                "task_bike",
                "visit_task",
                "visit",
                "carried_bike",
                "driver_session",
                "driver_stop_lock",
                "driver",
                "station_copy",
                "center_region",
                "region_district",
                "center_state",
                "center_copy",
                "relocation_departure_time",
                "tenant_active_period",
                "tenant_snapshot",
                "copy_sync",
                "assignment_audit")) {
            jdbc.sql("delete from " + table).update();
        }
        jdbc.sql("""
                insert into tenant_snapshot(
                    singleton_id, current_status, applied_no, applied_at, latest_change_no, history_checked_no)
                values (1, 'ACTIVE', 1, '2026-12-19T00:00:00+09:00', 1, 0)
                """).update();
        setDepartureTimes("09:00", "13:00", "17:00");
        jdbc.sql("""
                insert into center_copy(center_id, center_name, address, latitude, longitude, use_status, center_version)
                values (?, '강변정비센터', '서울 광진구 강변로 1', 37.53125, 127.02045, 'ENABLED', 1),
                       (?, '강남정비센터', '서울 강남구 테헤란로 2', 37.50100, 127.03900, 'ENABLED', 1)
                """).params(CENTER_A, CENTER_B).update();
        jdbc.sql("""
                insert into driver(driver_id, driver_name, account_status, account_version, center_id, normal_load, broken_load)
                values (?, '김기사', 'ACTIVE', 1, ?, 4, 1),
                       (?, '박기사', 'ACTIVE', 1, ?, 3, 2),
                       (?, '이기사', 'ACTIVE', 1, null, 0, 0)
                """).params(DRIVER_1, CENTER_A, DRIVER_2, CENTER_A, DRIVER_3).update();
        jdbc.sql("""
                insert into station_copy(station_id, district_code, admin_dong_code, latitude, longitude, rack_count, status, station_version, center_id)
                values (?, '11215', '1121510100', 37.535, 127.025, 20, 'OPERATING', 1, ?),
                       (?, '11215', '1121510200', 37.538, 127.029, 15, 'OPERATING', 1, ?),
                       (?, '11215', '1121510300', 37.540, 127.031, 10, 'PAUSED', 1, ?)
                """)
                .params(STATION_1, CENTER_A, STATION_2, CENTER_A, STATION_PAUSED, CENTER_A)
                .update();
    }

    @Test
    @DisplayName("F-FOP-05 기본 1: 홈 조회에서 활성 세션, 당일 KST 실적, 처리 중 스캔, 다음 방문, 종료 예정 시각을 반환한다")
    void homeReturnsActiveSessionTodayMetricsNextVisitAndClosureSchedule() throws Exception {
        String sessionId = startSessionAndGetId(DRIVER_1, "{\"latitude\":37.5312,\"longitude\":127.0204}");

        // 종료 예정 설정
        jdbc.sql("""
                update tenant_snapshot
                   set latest_change_no = 2,
                       reservation_no = 2,
                       scheduled_status = 'ENDED',
                       scheduled_at = '2026-12-31T23:59:00+09:00'
                 where singleton_id = 1
                """).update();

        OffsetDateTime todayNoon = dbTime.now()
                .atZone(SEOUL_ZONE)
                .toLocalDate()
                .atTime(12, 0)
                .atZone(SEOUL_ZONE)
                .toOffsetDateTime();
        OffsetDateTime yesterday = todayNoon.minusDays(1);

        // PLANNED (seq=1)과 WORKING (seq=2) 방문이 모두 있으면 WORKING이 우선한다
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, eta_at, plan_version, started_at)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'PLANNED', 'AUTO', '2026-12-24T14:25:00+09:00', 10, null),
                       (?, ?, ?, ?, 'STATION', ?, 2, 'WORKING', 'AUTO', '2026-12-24T14:10:00+09:00', 10, now())
                """)
                .params(
                        VISIT_1, DRIVER_1, sessionId, CENTER_A, STATION_1, VISIT_2, DRIVER_1, sessionId, CENTER_A,
                        STATION_2)
                .update();

        // 입고 2건(CENTER_INTAKE, DIRECT_INTAKE) 준비
        jdbc.sql("""
                insert into intake(intake_id, bike_no, center_id, source, status, driver_id, completed_at)
                values ('intake-1', '001-000105', ?, 'DRIVER_UNLOAD', 'CONFIRMED', ?, now()),
                       ('intake-2', '001-000106', ?, 'DIRECT', 'CONFIRMED', ?, now())
                """).params(CENTER_A, DRIVER_1, CENTER_A, DRIVER_1).update();

        // 당일 확정 스캔: 정상 회수 1, 점검 수거(is_inspection=true) 1, 정상 배치 1, 미배치 최초 거치 1(제외), 회수 1, 입고 2, 처리 중 1, 전일 확정 1(제외)
        insertScan(
                "scan-01",
                DRIVER_1,
                sessionId,
                "001-000101",
                "NORMAL_COLLECT",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                false,
                todayNoon);
        insertScan(
                "scan-02",
                DRIVER_1,
                sessionId,
                "001-000102",
                "NORMAL_COLLECT",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                true,
                todayNoon);
        insertScan(
                "scan-03",
                DRIVER_1,
                sessionId,
                "001-000103",
                "NORMAL_DEPLOY",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                false,
                todayNoon);
        insertScan(
                "scan-04",
                DRIVER_1,
                sessionId,
                "001-000104",
                "FIRST_DOCK",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                false,
                todayNoon);
        insertScan(
                "scan-05",
                DRIVER_1,
                sessionId,
                "001-000107",
                "RECOVER",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                false,
                todayNoon);
        insertScan(
                "scan-06",
                DRIVER_1,
                sessionId,
                "001-000105",
                "CENTER_INTAKE",
                "CONFIRMED",
                null,
                CENTER_A,
                "intake-1",
                false,
                todayNoon);
        insertScan(
                "scan-07",
                DRIVER_1,
                sessionId,
                "001-000106",
                "DIRECT_INTAKE",
                "CONFIRMED",
                null,
                CENTER_A,
                "intake-2",
                false,
                todayNoon);
        insertScan(
                "scan-08",
                DRIVER_1,
                sessionId,
                "001-000108",
                "NORMAL_COLLECT",
                "PROCESSING",
                STATION_1,
                null,
                null,
                false,
                todayNoon);
        insertScan(
                "scan-09",
                DRIVER_1,
                sessionId,
                "001-000109",
                "NORMAL_COLLECT",
                "CONFIRMED",
                STATION_1,
                null,
                null,
                false,
                yesterday);

        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.driverId").value(DRIVER_1))
                .andExpect(jsonPath("$.data.lockStatus").value("NORMAL"))
                .andExpect(jsonPath("$.data.session.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.session.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.session.scheduledDepartureAt").isEmpty())
                .andExpect(jsonPath("$.data.center.centerId").value(CENTER_A))
                .andExpect(jsonPath("$.data.center.centerName").value("강변정비센터"))
                .andExpect(jsonPath("$.data.normalLoad").value(4))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.extraCapacity").value(10))
                .andExpect(jsonPath("$.data.pendingScanCount").value(1))
                .andExpect(jsonPath("$.data.today.collectedQty").value(1))
                .andExpect(jsonPath("$.data.today.deployedQty").value(1))
                .andExpect(jsonPath("$.data.today.recoveredCount").value(2))
                .andExpect(jsonPath("$.data.today.centerIntakeCount").value(2))
                .andExpect(jsonPath("$.data.nextVisit.visitId").value(VISIT_2))
                .andExpect(jsonPath("$.data.nextVisit.stationId").value(STATION_2))
                .andExpect(jsonPath("$.data.departureTimes[0]").value("09:00"))
                .andExpect(jsonPath("$.data.departureTimes[1]").value("13:00"))
                .andExpect(jsonPath("$.data.departureTimes[2]").value("17:00"))
                .andExpect(jsonPath("$.data.nextDepartureAt").value("2026-12-27T13:00:00+09:00"))
                .andExpect(jsonPath("$.data.closureScheduledAt").value("2026-12-31T23:59:00+09:00"));
    }

    @Test
    @DisplayName("F-FOP-05 기본 1·권한: 사본 없는 기사는 404, 비기사·타 지자체 요청은 403을 반환한다")
    void homeValidatesDriverExistenceAndRoleScope() throws Exception {
        mvc.perform(get("/driver/field-ops/home").with(driver("unknown-driver")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_NOT_FOUND"));

        mvc.perform(get("/driver/field-ops/home")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(TENANT_MASTER, ADMIN_USER)
                                .userTenant(SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));

        mvc.perform(get("/driver/field-ops/home")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(DRIVER, DRIVER_1)
                                .userTenant(DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));
    }

    @Test
    @DisplayName("F-FOP-05 기본 2·3, E1: 업무 시작은 201로 세션을 만들고 재요청은 200으로 기존 세션을 복원한다")
    void startSessionCreatesThenRestoresIdempotently() throws Exception {
        // GPS 없이 시작 가능하며 driver GPS 컬럼은 NULL 유지
        String sessionId = startSessionAndGetId(DRIVER_1, "{}");

        Long recalcAfterCreate = jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query(Long.class)
                .single();
        assertThat(recalcAfterCreate).isEqualTo(1L);
        assertThat(jdbc.sql("select last_latitude from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query()
                        .singleRow()
                        .get("last_latitude"))
                .isNull();

        // 지자체 상태가 PAUSED로 바뀌어도 이미 시작한 세션 복원은 200으로 허용(D-FOP-28)
        jdbc.sql(
                        "update tenant_snapshot set current_status = 'PAUSED', applied_no = 2, latest_change_no = 2 where singleton_id = 1")
                .update();

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":37.5312,\"longitude\":127.0204}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.centerId").value(CENTER_A))
                .andExpect(jsonPath("$.data.normalLoad").value(4))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.isRestored").value(true));

        Long recalcAfterRestore = jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query(Long.class)
                .single();
        assertThat(recalcAfterRestore).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-FOP-05 E1·입력: 센터 미배정, 중지 잠금·비활성 계정, 좌표 형식 오류는 업무 시작을 거절한다")
    void startSessionRejectsUnassignedLockedOrInvalidCoordinates() throws Exception {
        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_NOT_ASSIGNED"));

        jdbc.sql("update driver set lock_status = 'STOP_PENDING', stop_request_id = 'stop-1' where driver_id = ?")
                .param(DRIVER_2)
                .update();
        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_LOCKED"));

        jdbc.sql(
                        "update driver set lock_status = 'NORMAL', stop_request_id = null, account_status = 'STOPPING' where driver_id = ?")
                .param(DRIVER_2)
                .update();
        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_LOCKED"));

        jdbc.sql("update driver set account_status = 'STOPPED' where driver_id = ?")
                .param(DRIVER_2)
                .update();
        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_LOCKED"));

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":37.5}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"latitude\":91.0,\"longitude\":127.0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"REGISTERED", "PAUSED", "ENDED"})
    @DisplayName("F-FOP-05 E3(D-FOP-28): 지자체 사본 현재 상태가 READY·ACTIVE가 아니면 업무 시작을 거절한다")
    void startSessionRejectsNonOperatingTenant(String statusName) throws Exception {
        jdbc.sql("update tenant_snapshot set current_status = ? where singleton_id = 1")
                .param(statusName)
                .update();

        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_TENANT_NOT_OPERATING"))
                .andExpect(jsonPath("$.message").value("준비 또는 운영 중인 지자체가 아닙니다."));
    }

    @Test
    @DisplayName("F-FOP-05 기본 2(D-FOP-28): 지자체 사본 현재 상태가 READY이면 새 업무 시작을 허용한다")
    void startSessionAllowsReadyTenant() throws Exception {
        jdbc.sql("update tenant_snapshot set current_status = 'READY' where singleton_id = 1")
                .update();

        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("ACTIVE"))
                .andExpect(jsonPath("$.data.isRestored").value(false));
    }

    @Test
    @DisplayName("F-FOP-05 E3(D-FOP-28): 종료 예정만 있고 현재 상태가 ACTIVE면 업무 시작을 허용하고, 사본이 없으면 거절한다")
    void startSessionAllowsScheduledClosureWhenActiveAndRejectsMissingSnapshot() throws Exception {
        jdbc.sql("""
                update tenant_snapshot
                   set latest_change_no = 2,
                       reservation_no = 2,
                       scheduled_status = 'ENDED',
                       scheduled_at = '2026-12-31T23:59:00+09:00'
                 where singleton_id = 1
                """).update();

        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isRestored").value(false));

        jdbc.sql("delete from tenant_snapshot").update();
        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_TENANT_NOT_OPERATING"));
    }

    @Test
    @DisplayName("F-FOP-05 A1(NF-FOP-02): 업무 종료 시 GPS를 비우고 적재량은 유지하며 미착수 방문·작업·회수 대상을 해제한다")
    void endSessionClearsGpsReleasesPlannedVisitsAndIsIdempotent() throws Exception {
        String sessionId = startSessionAndGetId(DRIVER_1, "{\"latitude\":37.5312,\"longitude\":127.0204}");

        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, plan_version)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'PLANNED', 'AUTO', 5)
                """).params(VISIT_1, DRIVER_1, sessionId, CENTER_A, STATION_1).update();
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, priority, origin)
                values (?, ?, ?, 'BROKEN_RECOVER', ?, 'OPEN', 1, 2, 'AUTO')
                """).params(TASK_1, CENTER_A, STATION_1, VISIT_1).update();
        jdbc.sql("insert into task_bike(task_id, bike_no, status) values (?, '001-000501', 'PENDING')")
                .param(TASK_1)
                .update();

        // 이미 시작한 세션은 지자체가 PAUSED여도 업무 종료 허용(D-FOP-28)
        jdbc.sql(
                        "update tenant_snapshot set current_status = 'PAUSED', applied_no = 2, latest_change_no = 2 where singleton_id = 1")
                .update();

        String body = "{\"sessionId\":\"" + sessionId + "\"}";
        String firstBody = mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.status").value("ENDED"))
                .andExpect(jsonPath("$.data.endReason").value("DRIVER"))
                .andExpect(jsonPath("$.data.releasedVisitCount").value(1))
                .andExpect(jsonPath("$.data.normalLoad").value(4))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();

        // GPS 3컬럼 비워짐(NF-FOP-02), 작업·자전거 해제 확인
        var gps = jdbc.sql(
                        "select active_session_id, last_latitude, last_longitude, gps_updated_at from driver where driver_id = ?")
                .param(DRIVER_1)
                .query()
                .singleRow();
        assertThat(gps.get("active_session_id")).isNull();
        assertThat(gps.get("last_latitude")).isNull();
        assertThat(gps.get("last_longitude")).isNull();
        assertThat(gps.get("gps_updated_at")).isNull();

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_1)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_1)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ?")
                        .param(TASK_1)
                        .query(String.class)
                        .single())
                .isEqualTo("RELEASED");
        assertThat(jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);

        // 같은 세션 재종료 요청 시 200 멱등 응답 및 recalc 미증가
        String retryBody = mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(json.readTree(retryBody).path("data"))
                .isEqualTo(json.readTree(firstBody).path("data"));
        assertThat(jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);
    }

    @Test
    @DisplayName("F-FOP-05 E2: 작업 중 방문이나 처리 중 스캔이 남으면 업무 종료를 거절하고, 남의 세션은 404를 반환한다")
    void endSessionRejectsWorkingVisitPendingScanAndForeignSession() throws Exception {
        String sessionId = startSessionAndGetId(DRIVER_1, "{}");

        // 다른 기사 세션 번호로 종료 시도 → 404
        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sessionId + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_FOUND"));

        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + SESSION_MISSING + "\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_FOUND"));

        // WORKING 방문 잔존 → FOP_VISIT_NOT_COMPLETED
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, plan_version, started_at)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'WORKING', 'AUTO', 1, now())
                """).params(VISIT_1, DRIVER_1, sessionId, CENTER_A, STATION_1).update();

        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sessionId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_COMPLETED"));

        // 방문은 완료되었으나 PROCESSING 스캔 잔존 → FOP_SCAN_PENDING
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_1)
                .update();
        insertScan(
                "scan-pending",
                DRIVER_1,
                sessionId,
                "001-000601",
                "NORMAL_COLLECT",
                "PROCESSING",
                STATION_1,
                null,
                null,
                false,
                OffsetDateTime.now(SEOUL_ZONE));

        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sessionId + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));
    }

    @Test
    @DisplayName("F-FOP-05 동시성: 동일 기사 동시 업무 시작은 세션 1건만 생성하고 한쪽은 201, 한쪽은 200 복원으로 답한다")
    void concurrentStartSessionCreatesSingleActiveSession() throws Exception {
        List<Integer> statuses = runConcurrently(List.of(
                () -> mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).containsExactlyInAnyOrder(201, 200);
        int activeCount = jdbc.sql("select count(*) from driver_session where driver_id = ? and status = 'ACTIVE'")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        assertThat(activeCount).isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-05·F-FOP-02 동시성: 업무 시작과 소속 센터 변경이 동시에 오면 기사 행 잠금으로 불변식을 지킨다")
    void concurrentStartSessionAndAssignDriverPreserveInvariants() throws Exception {
        // 적재량 0인 기사로 준비
        jdbc.sql("update driver set normal_load = 0, broken_load = 0 where driver_id = ?")
                .param(DRIVER_2)
                .update();

        var admin = TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(TENANT_MASTER, ADMIN_USER)
                .userTenant(SEOUL);

        List<Integer> statuses = runConcurrently(List.of(
                () -> mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_2)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(patch("/admin/field-ops/drivers/" + DRIVER_2 + "/center")
                                .with(admin)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"centerId\":\"" + CENTER_B + "\"}"))
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).contains(201);
        String driverCenter = jdbc.sql("select center_id from driver where driver_id = ?")
                .param(DRIVER_2)
                .query(String.class)
                .single();
        String sessionCenter = jdbc.sql(
                        "select center_id from driver_session where driver_id = ? and status = 'ACTIVE'")
                .param(DRIVER_2)
                .query(String.class)
                .single();
        assertThat(sessionCenter).isEqualTo(driverCenter);
    }

    @Test
    @DisplayName("F-FOP-13 기본·E2(D-FOP-26·27): 센터별 운행 현황, 수동 회수 차감, 다중 기사 잔량 합산, 확정 계획 없음 응답을 반환한다")
    void operationStatusAggregatesTrucksManualRecoveryAndStationRemainingQuantities() throws Exception {
        String s1 = startSessionAndGetId(DRIVER_1, "{}");
        String s2 = startSessionAndGetId(DRIVER_2, "{}");

        // 비활성 기사(적재 5대)는 운행 현황 집계에서 제외되어야 함
        jdbc.sql("""
                insert into driver(driver_id, driver_name, account_status, account_version, center_id, normal_load, broken_load)
                values ('driver-off', '휴무기사', 'ACTIVE', 1, ?, 5, 0)
                """).param(CENTER_A).update();

        jdbc.sql(
                        "update center_state set plan_version = 318, plan_confirmed_at = '2026-12-24T14:10:20+09:00' where center_id = ?")
                .param(CENTER_A)
                .update();

        // DRIVER_1: STATION_1 WORKING (배치 5 중 2 완료 → 잔량 3) + OUTSIDE 수동 회수(예정 1대 미완료)
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, is_arrival_protected, eta_at, plan_version, started_at)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'WORKING', 'AUTO', false, '2026-12-24T14:05:00+09:00', 318, now())
                """).params(VISIT_1, DRIVER_1, s1, CENTER_A, STATION_1).update();
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    target_latitude, target_longitude, location_checked_at, visit_seq, status, origin, plan_version)
                values (?, ?, ?, ?, 'OUTSIDE', null, 37.532, 127.022, now(), 2, 'PLANNED', 'MANUAL', 318)
                """).params(VISIT_OUTSIDE, DRIVER_1, s1, CENTER_A).update();

        // DRIVER_2: STATION_1 PLANNED (도착 임박 보호, 배치 4 중 1 완료 → 잔량 3, 수거 2 중 3 완료 → 0 하한, 고장 회수 1 제외)
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, is_arrival_protected, eta_at, plan_version)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'PLANNED', 'AUTO', true, '2026-12-24T14:25:00+09:00', 318)
                """).params(VISIT_2, DRIVER_2, s2, CENTER_A, STATION_1).update();

        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, done_qty, priority, applied_rule, origin)
                values (?, ?, ?, 'NORMAL_DEPLOY', ?, 'OPEN', 5, 2, 3, 'AI_TARGET', 'AUTO'),
                       (?, ?, ?, 'NORMAL_DEPLOY', ?, 'OPEN', 4, 1, 3, 'AI_TARGET', 'AUTO'),
                       (?, ?, ?, 'NORMAL_COLLECT', ?, 'OPEN', 2, 3, 3, 'AI_TARGET', 'AUTO'),
                       (?, ?, ?, 'BROKEN_RECOVER', ?, 'OPEN', 1, 0, 2, null, 'AUTO'),
                       (?, ?, null, 'BROKEN_RECOVER', ?, 'OPEN', 1, 0, 2, null, 'MANUAL'),
                       (?, ?, ?, 'NORMAL_DEPLOY', null, 'OPEN', 7, 0, 3, 'AI_TARGET', 'AUTO')
                """)
                .params(
                        TASK_1,
                        CENTER_A,
                        STATION_1,
                        VISIT_1,
                        TASK_2,
                        CENTER_A,
                        STATION_1,
                        VISIT_2,
                        TASK_3,
                        CENTER_A,
                        STATION_1,
                        VISIT_2,
                        TASK_4,
                        CENTER_A,
                        STATION_1,
                        VISIT_2,
                        TASK_OUTSIDE,
                        CENTER_A,
                        VISIT_OUTSIDE,
                        TASK_UNASSIGNED,
                        CENTER_A,
                        STATION_2)
                .update();

        // CENTER_A: workingTruckCount=2, manualRecoveryTruckCount=1, normalLoad=7, brokenLoad=3,
        // freeCapacity=2*15-7-3-1=19
        // CENTER_B: 확정 계획 없음(E2), 기사 0명 → 200 응답, planVersion=0, workingTruckCount=0
        String statusBody = mvc.perform(
                        get("/internal/field-ops/operation-status").with(prediction()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.centers.length()").value(2))
                .andExpect(jsonPath("$.data.centers[0].centerId").value(CENTER_A))
                .andExpect(jsonPath("$.data.centers[0].statusAt").isNotEmpty())
                .andExpect(jsonPath("$.data.centers[0].planVersion").value(318))
                .andExpect(jsonPath("$.data.centers[0].workingTruckCount").value(2))
                .andExpect(
                        jsonPath("$.data.centers[0].manualRecoveryTruckCount").value(1))
                .andExpect(jsonPath("$.data.centers[0].normalLoad").value(7))
                .andExpect(jsonPath("$.data.centers[0].brokenLoad").value(3))
                .andExpect(jsonPath("$.data.centers[0].freeCapacity").value(19))
                // PAUSED 대여소는 제외되고 OPERATING 2곳만 포함
                .andExpect(jsonPath("$.data.centers[0].stations.length()").value(2))
                .andExpect(jsonPath("$.data.centers[0].stations[0].stationId").value(STATION_1))
                .andExpect(jsonPath("$.data.centers[0].stations[0].remainingDeployQty")
                        .value(6))
                .andExpect(jsonPath("$.data.centers[0].stations[0].remainingCollectQty")
                        .value(0))
                .andExpect(jsonPath("$.data.centers[0].stations[0].isWorking").value(true))
                .andExpect(jsonPath("$.data.centers[0].stations[0].isArrivalProtected")
                        .value(true))
                .andExpect(jsonPath("$.data.centers[0].stations[0].nextEtaAt").value("2026-12-24T14:25:00+09:00"))
                // 미배정 작업은 잔량에 포함하지 않음
                .andExpect(jsonPath("$.data.centers[0].stations[1].stationId").value(STATION_2))
                .andExpect(jsonPath("$.data.centers[0].stations[1].remainingDeployQty")
                        .value(0))
                .andExpect(jsonPath("$.data.centers[0].stations[1].nextEtaAt").doesNotExist())
                // CENTER_B (E2 확정 계획 없음)
                .andExpect(jsonPath("$.data.centers[1].centerId").value(CENTER_B))
                .andExpect(jsonPath("$.data.centers[1].statusAt").isNotEmpty())
                .andExpect(jsonPath("$.data.centers[1].planVersion").value(0))
                .andExpect(jsonPath("$.data.centers[1].workingTruckCount").value(0))
                .andExpect(jsonPath("$.data.centers[1].freeCapacity").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();

        // statusAt은 조회 시점의 DB 시각이며 한 스냅샷의 모든 센터가 동일한 시각을 반환한다(#145)
        var statusTree = json.readTree(statusBody).path("data").path("centers");
        String statusAtA = statusTree.get(0).path("statusAt").asString();
        String statusAtB = statusTree.get(1).path("statusAt").asString();
        assertThat(statusAtA).isEqualTo(statusAtB).endsWith("+09:00");
        assertThat(OffsetDateTime.parse(statusAtA)).isAfter(OffsetDateTime.parse("2026-12-24T14:10:20+09:00"));

        // centerId 단건 필터 조회
        mvc.perform(get("/internal/field-ops/operation-status")
                        .param("centerId", CENTER_B)
                        .with(prediction()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.centers.length()").value(1))
                .andExpect(jsonPath("$.data.centers[0].centerId").value(CENTER_B));
    }

    @Test
    @DisplayName("F-FOP-13 동시성(#145): 전체 센터 운행 현황 조회는 REPEATABLE_READ 스냅샷으로 대여소 중복·누락 없이 반환한다")
    void operationStatusReadsConsistentSnapshotDuringConcurrentStationTransfer() throws Exception {
        var method =
                com.moduta.fieldops.application.operation.GetOperationStatus.class.getMethod("execute", String.class);
        var txAnnotation = method.getAnnotation(org.springframework.transaction.annotation.Transactional.class);
        assertThat(txAnnotation).isNotNull();
        assertThat(txAnnotation.readOnly()).isTrue();
        assertThat(txAnnotation.isolation())
                .isEqualTo(org.springframework.transaction.annotation.Isolation.REPEATABLE_READ);

        var done = new java.util.concurrent.atomic.AtomicBoolean(false);
        var errors = new java.util.concurrent.CopyOnWriteArrayList<Throwable>();
        try (var pool = Executors.newFixedThreadPool(2)) {
            var writer = pool.submit(() -> {
                boolean toB = true;
                while (!done.get()) {
                    jdbc.sql("update station_copy set center_id = ? where station_id = ?")
                            .params(toB ? CENTER_B : CENTER_A, STATION_1)
                            .update();
                    toB = !toB;
                }
            });
            var reader = pool.submit(() -> {
                try {
                    for (int i = 0; i < 20; i++) {
                        String body = mvc.perform(get("/internal/field-ops/operation-status")
                                        .with(prediction()))
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsString();
                        var seen = new java.util.ArrayList<String>();
                        for (var center : json.readTree(body).path("data").path("centers")) {
                            for (var station : center.path("stations")) {
                                seen.add(station.path("stationId").asString());
                            }
                        }
                        assertThat(seen).containsExactlyInAnyOrder(STATION_1, STATION_2);
                    }
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.set(true);
                }
            });
            reader.get();
            writer.get();
        }
        assertThat(errors).isEmpty();
    }

    @Test
    @DisplayName("F-FOP-13 E1·인증: 없는 센터 404, 타 지자체 403(FOP_TENANT_MISMATCH), 비허용 호출자 403, 미인증 401")
    void operationStatusEnforcesAuthTenantAndCenterValidation() throws Exception {
        mvc.perform(get("/internal/field-ops/operation-status")
                        .param("centerId", MISSING_CENTER)
                        .with(prediction()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_NOT_FOUND"));

        mvc.perform(get("/internal/field-ops/operation-status")
                        .param("centerId", "not-a-uuid")
                        .with(prediction()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        mvc.perform(get("/internal/field-ops/operation-status")
                        .with(TrustedRequests.fromService(ServiceModule.PREDICTION, DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_TENANT_MISMATCH"));

        mvc.perform(get("/internal/field-ops/operation-status")
                        .with(TrustedRequests.fromService(ServiceModule.ACCOUNT).tenant(SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));

        mvc.perform(get("/internal/field-ops/operation-status"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("FOP_INTERNAL_AUTH_REQUIRED"));
    }

    @Test
    @DisplayName("F-FOP-11 지자체 사본: EV-TNT-02 현재 상태·예정 반영, 역전·타 지자체 무시, API-TNT-29 트랜잭션 밖 대조")
    void tenantSnapshotSyncHandlesEventsAndDailyReconciliation() throws Exception {
        jdbc.sql("delete from tenant_snapshot").update();

        // 타 지자체(002) 이벤트는 무시
        events.tenant(envelope(
                "002",
                Map.of(
                        "tenantId", "002",
                        "changeType", "APPLY",
                        "changeNo", 1,
                        "appliedNo", 1,
                        "operationStatus", "ACTIVE",
                        "appliedAt", "2026-12-24T09:00:00+09:00")));
        assertThat(jdbc.sql("select count(*) from tenant_snapshot")
                        .query(Integer.class)
                        .single())
                .isEqualTo(0);

        // 빈 사본에 SCHEDULE(2)이 먼저 도착해도 적용 확정 전이므로 현재 상태가 ACTIVE로 바뀌지 않는다
        events.tenant(envelope(
                "001",
                Map.of(
                        "tenantId", "001",
                        "changeType", "SCHEDULE",
                        "changeNo", 2,
                        "appliedNo", 1,
                        "operationStatus", "ACTIVE",
                        "appliedAt", "2026-12-24T09:00:00+09:00",
                        "reservation",
                                Map.of(
                                        "reservationNo", 2,
                                        "targetStatus", "ENDED",
                                        "effectiveAt", "2026-12-31T23:59:00+09:00"))));

        var beforeApply = jdbc.sql(
                        "select current_status, applied_no, latest_change_no, scheduled_status from tenant_snapshot where singleton_id = 1")
                .query()
                .singleRow();
        assertThat(beforeApply.get("current_status")).isEqualTo("REGISTERED");
        assertThat(((Number) beforeApply.get("applied_no")).longValue()).isEqualTo(0L);
        assertThat(((Number) beforeApply.get("latest_change_no")).longValue()).isEqualTo(2L);
        assertThat(beforeApply.get("scheduled_status")).isEqualTo("ENDED");

        mvc.perform(post("/driver/field-ops/sessions/start").with(driver(DRIVER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_TENANT_NOT_OPERATING"));

        // 뒤늦게 도착한 APPLY(1)는 현재 상태만 ACTIVE로 반영하고 더 최신인 SCHEDULE(2) 예정을 보존한다
        events.tenant(envelope(
                "001",
                Map.of(
                        "tenantId", "001",
                        "changeType", "APPLY",
                        "changeNo", 1,
                        "appliedNo", 1,
                        "operationStatus", "ACTIVE",
                        "appliedAt", "2026-12-24T09:00:00+09:00")));

        // 오래된 이벤트(changeNo=1, appliedNo=1)는 덮어쓰지 못함
        events.tenant(envelope(
                "001",
                Map.of(
                        "tenantId", "001",
                        "changeType", "APPLY",
                        "changeNo", 1,
                        "appliedNo", 1,
                        "operationStatus", "READY",
                        "appliedAt", "2026-12-24T08:00:00+09:00")));

        var row = jdbc.sql(
                        "select current_status, applied_no, latest_change_no, scheduled_status from tenant_snapshot where singleton_id = 1")
                .query()
                .singleRow();
        assertThat(row.get("current_status")).isEqualTo("ACTIVE");
        assertThat(((Number) row.get("applied_no")).longValue()).isEqualTo(1L);
        assertThat(((Number) row.get("latest_change_no")).longValue()).isEqualTo(2L);
        assertThat(row.get("scheduled_status")).isEqualTo("ENDED");

        // API-TNT-29 503 오류 시 기존 사본을 그대로 보존한다
        org.mockito.Mockito.doThrow(
                        com.moduta.common.core.error.RemoteCallException.error("tenant", 503, "TNT_SOURCE_UNAVAILABLE"))
                .when(tenantClient)
                .status("001");
        reconcileTenant.execute();
        assertThat(jdbc.sql("select current_status from tenant_snapshot where singleton_id = 1")
                        .query(String.class)
                        .single())
                .isEqualTo("ACTIVE");
        jdbc.sql("delete from copy_sync where target = 'TENANT'").update();

        // API-TNT-29 일일 대조: 트랜잭션 밖에서 호출 후 최신 상태 반영 + 같은 날 재실행 시 중복 호출 안 함
        org.mockito.Mockito.doAnswer(inv -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    return json.readTree("""
                    {"data":{
                      "tenantId":"001",
                      "operationStatus":"PAUSED",
                      "appliedNo":3,
                      "appliedAt":"2026-12-24T10:00:00+09:00",
                      "latestChangeNo":3,
                      "reservation":null
                    }}
                    """);
                })
                .when(tenantClient)
                .status("001");

        reconcileTenant.execute();
        reconcileTenant.execute();

        verify(tenantClient, times(2)).status("001");
        var synced = jdbc.sql(
                        "select current_status, applied_no, latest_change_no, scheduled_status from tenant_snapshot where singleton_id = 1")
                .query()
                .singleRow();
        assertThat(synced.get("current_status")).isEqualTo("PAUSED");
        assertThat(((Number) synced.get("applied_no")).longValue()).isEqualTo(3L);
        assertThat(synced.get("scheduled_status")).isNull();
    }

    @Test
    @DisplayName("F-FOP-05 E4 · D-FOP-37: 재배치 출발 시간이 미설정이면 새 업무 시작을 409로 거절하고 홈에는 빈 배열과 null을 반환한다")
    void startRejectsWhenDepartureTimesNotConfiguredAndHomeReturnsEmpty() throws Exception {
        setDepartureTimes();

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DEPARTURE_TIME_NOT_CONFIGURED"));

        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes").isArray())
                .andExpect(jsonPath("$.data.departureTimes").isEmpty())
                .andExpect(jsonPath("$.data.nextDepartureAt").isEmpty());
    }

    @Test
    @DisplayName("F-FOP-05 E4 · D-FOP-37: 당일 가장 이른 출발 시각 30분 전 이전이면 거절하고 출발 시간 교체 시 즉시 새 최솟값을 적용한다")
    void startRejectsBeforeEarliestDepartureWindowAndAppliesReplacementImmediately() throws Exception {
        clock.moveTo(ZonedDateTime.parse("2026-12-27T08:29:59+09:00"));

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BEFORE_DEPARTURE_TIME"));

        // 출발 시간을 08:50, 13:00으로 교체하면 08:29:59는 [08:20, 08:50] 구간에 해당해 즉시 허용된다
        setDepartureTimes("08:50", "13:00");

        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.scheduledDepartureAt").value("2026-12-27T08:50:00+09:00"))
                .andExpect(jsonPath("$.data.isRestored").value(false));
    }

    @Test
    @DisplayName("F-FOP-05 기본 3 · D-FOP-37: [출발 시각 - 30분, 출발 시각] 구간 시작 시 가장 이른 해당 출발 시각을 기록하고 구간 밖은 null을 저장한다")
    void startAssignsEarliestMatchingScheduledDepartureAtAcrossBoundaries() throws Exception {
        setDepartureTimes("09:00", "09:20");

        // 08:30:00 — 09:00 구간의 하한 경계 포함
        clock.moveTo(ZonedDateTime.parse("2026-12-27T08:30:00+09:00"));
        String s1 = startSessionAndVerifyDeparture(DRIVER_1, "2026-12-27T09:00:00+09:00");
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.session.sessionId").value(s1))
                .andExpect(jsonPath("$.data.session.scheduledDepartureAt").value("2026-12-27T09:00:00+09:00"));
        endSession(DRIVER_1, s1);

        // 08:55:00 — [08:30, 09:00]과 [08:50, 09:20]에 모두 해당하면 가장 이른 09:00 배정
        clock.moveTo(ZonedDateTime.parse("2026-12-27T08:55:00+09:00"));
        String s2 = startSessionAndVerifyDeparture(DRIVER_1, "2026-12-27T09:00:00+09:00");
        endSession(DRIVER_1, s2);

        // 09:00:00 — 09:00 구간의 상한 경계 포함
        clock.moveTo(ZonedDateTime.parse("2026-12-27T09:00:00+09:00"));
        String s3 = startSessionAndVerifyDeparture(DRIVER_1, "2026-12-27T09:00:00+09:00");
        endSession(DRIVER_1, s3);

        // 09:00:01 — 09:00은 지났고 [08:50, 09:20] 구간에 해당하므로 09:20 배정
        clock.moveTo(ZonedDateTime.parse("2026-12-27T09:00:01+09:00"));
        String s4 = startSessionAndVerifyDeparture(DRIVER_1, "2026-12-27T09:20:00+09:00");
        endSession(DRIVER_1, s4);

        // 09:20:01 — 모든 구간 밖이지만 당일 첫 출발 - 30분 이후이므로 세션 시작 허용, scheduledDepartureAt은 null
        clock.moveTo(ZonedDateTime.parse("2026-12-27T09:20:01+09:00"));
        String s5 = startSessionAndVerifyDeparture(DRIVER_1, null);
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.session.sessionId").value(s5))
                .andExpect(jsonPath("$.data.session.scheduledDepartureAt").isEmpty());
    }

    @Test
    @DisplayName("F-FOP-05 E1·E4 · D-FOP-37: 이미 활성인 세션 복원은 출발 시간 삭제·변경 뒤에도 막지 않고 기존 예정 출발 시각을 반환한다")
    void restoreActiveSessionIsNotBlockedByDepartureTimeChanges() throws Exception {
        clock.moveTo(ZonedDateTime.parse("2026-12-27T08:40:00+09:00"));
        String sessionId = startSessionAndVerifyDeparture(DRIVER_1, "2026-12-27T09:00:00+09:00");

        // 출발 시간이 전부 삭제돼도 기존 활성 세션은 200으로 복원
        setDepartureTimes();
        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.scheduledDepartureAt").value("2026-12-27T09:00:00+09:00"))
                .andExpect(jsonPath("$.data.isRestored").value(true));

        // 출발 시간이 18:00으로 바뀌어 현재 시각(08:40)이 17:30 이전이 돼도 기존 활성 세션은 복원
        setDepartureTimes("18:00");
        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.sessionId").value(sessionId))
                .andExpect(jsonPath("$.data.scheduledDepartureAt").value("2026-12-27T09:00:00+09:00"))
                .andExpect(jsonPath("$.data.isRestored").value(true));
    }

    @Test
    @DisplayName("F-FOP-05 기본 1 · API-FOP-19 · D-FOP-37: 홈 조회는 출발 시간 오름차순 목록과 KST 기준 다음 출발 예정 시각을 반환한다")
    void homeReturnsSortedDepartureTimesAndNextDepartureAtAcrossDay() throws Exception {
        setDepartureTimes("17:00", "09:00", "13:00");

        clock.moveTo(ZonedDateTime.parse("2026-12-27T08:59:59+09:00"));
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes[0]").value("09:00"))
                .andExpect(jsonPath("$.data.departureTimes[1]").value("13:00"))
                .andExpect(jsonPath("$.data.departureTimes[2]").value("17:00"))
                .andExpect(jsonPath("$.data.nextDepartureAt").value("2026-12-27T09:00:00+09:00"));

        clock.moveTo(ZonedDateTime.parse("2026-12-27T09:00:00+09:00"));
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextDepartureAt").value("2026-12-27T09:00:00+09:00"));

        clock.moveTo(ZonedDateTime.parse("2026-12-27T09:00:01+09:00"));
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextDepartureAt").value("2026-12-27T13:00:00+09:00"));

        clock.moveTo(ZonedDateTime.parse("2026-12-27T17:00:01+09:00"));
        mvc.perform(get("/driver/field-ops/home").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nextDepartureAt").isEmpty());
    }

    private void setDepartureTimes(String... times) {
        jdbc.sql("delete from relocation_departure_time").update();
        for (String time : times) {
            jdbc.sql("insert into relocation_departure_time(departure_time, updated_by) values (cast(? as time), ?)")
                    .params(time, ADMIN_USER)
                    .update();
        }
    }

    private String startSessionAndVerifyDeparture(String driverId, String expectedScheduledDepartureAt)
            throws Exception {
        var actions = mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(driverId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isRestored").value(false));
        if (expectedScheduledDepartureAt == null) {
            actions.andExpect(jsonPath("$.data.scheduledDepartureAt").isEmpty());
        } else {
            actions.andExpect(jsonPath("$.data.scheduledDepartureAt").value(expectedScheduledDepartureAt));
        }
        String response = actions.andReturn().getResponse().getContentAsString();
        return json.readTree(response).path("data").path("sessionId").asString();
    }

    private void endSession(String driverId, String sessionId) throws Exception {
        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(driverId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sessionId\":\"" + sessionId + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ENDED"));
    }

    private String startSessionAndGetId(String driverId, String body) throws Exception {
        String response = mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(driverId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.isRestored").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return json.readTree(response).path("data").path("sessionId").asString();
    }

    private void insertScan(
            String scanId,
            String driverId,
            String sessionId,
            String bikeNo,
            String scanType,
            String status,
            String stationId,
            String centerId,
            String intakeId,
            boolean isInspection,
            OffsetDateTime scannedAt) {
        OffsetDateTime settledAt = "PROCESSING".equals(status) ? null : scannedAt;
        jdbc.sql("""
                insert into scan(
                    scan_id, driver_id, session_id, bike_no, scan_type, status,
                    station_id, center_id, intake_id, is_inspection, scanned_at, settled_at)
                values (:scanId, :driverId, :sessionId, :bikeNo, :scanType, :status,
                    :stationId, :centerId, :intakeId, :isInspection, :scannedAt, :settledAt)
                """)
                .param("scanId", scanId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("bikeNo", bikeNo)
                .param("scanType", scanType)
                .param("status", status)
                .param("stationId", stationId, Types.VARCHAR)
                .param("centerId", centerId, Types.VARCHAR)
                .param("intakeId", intakeId, Types.VARCHAR)
                .param("isInspection", isInspection)
                .param("scannedAt", scannedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("settledAt", settledAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private EventEnvelope envelope(String tenantId, Map<String, Object> payload) {
        return new EventEnvelope(
                UUID.randomUUID(), "EV-TNT-02", 1, OffsetDateTime.now(SEOUL_ZONE), tenantId, json.valueToTree(payload));
    }

    private static <T> List<T> runConcurrently(List<Callable<T>> tasks) throws Exception {
        var ready = new CountDownLatch(tasks.size());
        var go = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(tasks.size())) {
            var futures = tasks.stream()
                    .map(task -> pool.submit(() -> {
                        ready.countDown();
                        go.await();
                        return task.call();
                    }))
                    .toList();
            ready.await();
            go.countDown();
            var results = new java.util.ArrayList<T>(tasks.size());
            for (var future : futures) {
                results.add(future.get());
            }
            return results;
        }
    }
}
