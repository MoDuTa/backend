package com.moduta.fieldops.api;

import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.DRIVER;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.fieldops.application.scan.ReconcilePendingScans;
import com.moduta.fieldops.infra.client.RentalHttpClient;
import com.moduta.fieldops.infra.client.RentalHttpClient.FaultBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.ScanBody;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-06 추천 동선·위치·건너뛰기, F-FOP-07 재배치 QR 스캔·EV-FOP-01, F-FOP-11 미확정 스캔 자동 확인 통합·동시성 검증. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class DriverRouteAndScanIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String CENTER_B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";
    private static final String DRIVER_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String DRIVER_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String DRIVER_NO_CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632063";
    private static final String MISSING_DRIVER = "0193d4e7-1da0-7fa4-a501-f4c7b1632099";
    private static final String SESSION_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String STATION_1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String STATION_2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String VISIT_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632071";
    private static final String VISIT_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632072";
    private static final String VISIT_CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632073";
    private static final String VISIT_OUTSIDE = "0193d4e7-1da0-7fa4-a501-f4c7b1632074";
    private static final String TASK_COLLECT = "0193d4e7-1da0-7fa4-a501-f4c7b1632081";
    private static final String TASK_DEPLOY = "0193d4e7-1da0-7fa4-a501-f4c7b1632082";
    private static final String TASK_RECOVER = "0193d4e7-1da0-7fa4-a501-f4c7b1632083";
    private static final String SCAN_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632131";
    private static final String SCAN_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632132";
    private static final String SCAN_3 = "0193d4e7-1da0-7fa4-a501-f4c7b1632133";
    private static final String BIKE_1 = "001-000101";
    private static final String BIKE_2 = "001-000102";
    private static final String BIKE_3 = "001-000103";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    DatabaseTime dbTime;

    @Autowired
    ReconcilePendingScans reconcilePendingScans;

    @MockitoBean
    RentalHttpClient rentalClient;

    static TrustedRequests driver(String driverId) {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(DRIVER, driverId)
                .userTenant(SEOUL);
    }

    @BeforeEach
    void prepare() {
        for (String table : List.of(
                "outbox_event",
                "closure_handover",
                "scan",
                "intake",
                "not_found_report",
                "skip_cooldown",
                "task_assignment_change",
                "task_bike",
                "visit_task",
                "visit",
                "carried_bike",
                "driver_session",
                "driver_stop_lock",
                "driver",
                "recovery_target",
                "station_status",
                "truck_target",
                "station_stock_basis",
                "center_state",
                "ai_plan",
                "station_copy",
                "center_region",
                "region_district",
                "center_copy",
                "relocation_departure_time",
                "tenant_active_period",
                "tenant_snapshot")) {
            jdbc.sql("delete from " + table).update();
        }
        jdbc.sql("""
                insert into tenant_snapshot(
                    singleton_id, current_status, applied_no, applied_at, latest_change_no, history_checked_no)
                values (1, 'ACTIVE', 1, '2026-12-19T00:00:00+09:00', 1, 0)
                """).update();
        jdbc.sql("""
                insert into center_copy(center_id, center_name, address, latitude, longitude, use_status, center_version)
                values (?, '강변정비센터', '서울 광진구 강변로 1', 37.53125, 127.02045, 'ENABLED', 1),
                       (?, '강남정비센터', '서울 강남구 테헤란로 2', 37.50100, 127.03900, 'ENABLED', 1)
                """).params(CENTER_A, CENTER_B).update();
        jdbc.sql("""
                insert into station_copy(station_id, district_code, admin_dong_code, latitude, longitude, rack_count, status, station_version, center_id)
                values (?, '11215', '1121510100', 37.535, 127.025, 20, 'OPERATING', 1, ?),
                       (?, '11215', '1121510200', 37.538, 127.029, 15, 'OPERATING', 1, ?)
                """).params(STATION_1, CENTER_A, STATION_2, CENTER_A).update();
        jdbc.sql("""
                insert into driver(driver_id, driver_name, account_status, account_version, center_id, normal_load, broken_load)
                values (?, '김기사', 'ACTIVE', 1, ?, 2, 1),
                       (?, '박기사', 'ACTIVE', 1, ?, 0, 0),
                       (?, '이기사', 'ACTIVE', 1, null, 0, 0)
                """)
                .params(DRIVER_1, CENTER_A, DRIVER_2, CENTER_A, DRIVER_NO_CENTER)
                .update();
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
    }

    // -------------------------------------------------------------------------
    // F-FOP-06: API-FOP-22 추천 동선과 지도
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-06 기본 1 · API-FOP-22: 추천 동선 조회는 대여소·센터·대여소 밖 방문과 재고·목표·세부 작업·출발 시각을 반환한다")
    void routeReturnsOrderedVisitsStockTargetsAndTasks() throws Exception {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                insert into ai_plan(center_id, ai_plan_id, policy_seq, policy_id, window_start, window_end, source, received_at)
                values (:centerId, 'plan-1', 10, 'pol-1', :start, :end, 'EVENT', :received)
                """)
                .param("centerId", CENTER_A)
                .param("start", now.minusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("end", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("received", now.minusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into center_state(center_id, current_ai_plan_id, last_policy_seq, plan_version, plan_confirmed_at)
                values (:centerId, 'plan-1', 10, 318, :confirmedAt)
                """)
                .param("centerId", CENTER_A)
                .param("confirmedAt", now.minusMinutes(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        OffsetDateTime departure = now.plusMinutes(20);
        jdbc.sql("""
                update driver_session
                   set scheduled_departure_at = :dep, last_plan_departure_at = :dep
                 where session_id = :sessionId
                """)
                .param("dep", departure, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("sessionId", SESSION_1)
                .update();
        jdbc.sql("""
                insert into station_status(station_id, available_count, stock_as_of)
                values (:stationId, 3, :asOf)
                """)
                .param("stationId", STATION_1)
                .param("asOf", now.minusMinutes(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into recovery_target(bike_no, location_type, station_id, reason, report_summary, snapshot_at)
                values (:bikeNo, 'STATION', :stationId, 'BROKEN', '뒷바퀴 펑크', :snapshotAt)
                """)
                .param("bikeNo", BIKE_2)
                .param("stationId", STATION_1)
                .param("snapshotAt", now.minusMinutes(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into station_stock_basis(center_id, ai_plan_id, station_id, min_qty, target_qty, max_qty, is_policy_applied)
                values (?, 'plan-1', ?, 5, 9, 15, true)
                """).params(CENTER_A, STATION_1).update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:stationId, :centerId, 'plan-1', 10, 'pol-1', 'DEPLOY', 8, :validFrom, :validUntil, 'TARGET')
                """)
                .param("stationId", STATION_1)
                .param("centerId", CENTER_A)
                .param("validFrom", now.minusMinutes(3), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("validUntil", now.plusMinutes(7), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 3, "PLANNED");
        insertTask(TASK_DEPLOY, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_1, 4, 1, "AI_TARGET");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_1, 1, 2, null);
        jdbc.sql("""
                insert into task_bike(task_id, bike_no, report_summary, status)
                values (?, ?, '뒷바퀴 펑크', 'PENDING')
                """).params(TASK_RECOVER, BIKE_2).update();

        mvc.perform(get("/driver/field-ops/route").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planVersion").value(318))
                .andExpect(jsonPath("$.data.isForecastMissing").value(false))
                .andExpect(jsonPath("$.data.departureAt").isNotEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.visits.length()").value(3))
                .andExpect(jsonPath("$.data.visits[0].visitId").value(VISIT_1))
                .andExpect(jsonPath("$.data.visits[0].placeType").value("STATION"))
                .andExpect(jsonPath("$.data.visits[0].centerId").isEmpty())
                .andExpect(jsonPath("$.data.visits[0].stock.availableCount").value(3))
                .andExpect(jsonPath("$.data.visits[0].stock.brokenCount").value(1))
                .andExpect(jsonPath("$.data.visits[0].stock.minQty").value(5))
                .andExpect(jsonPath("$.data.visits[0].stock.targetQty").value(9))
                .andExpect(jsonPath("$.data.visits[0].stock.maxQty").value(15))
                .andExpect(jsonPath("$.data.visits[0].stock.targetStock").value(8))
                .andExpect(jsonPath("$.data.visits[0].tasks.length()").value(2))
                .andExpect(jsonPath("$.data.visits[0].tasks[0].workType").value("NORMAL_DEPLOY"))
                .andExpect(jsonPath("$.data.visits[0].tasks[1].bikes[0].bikeNo").value(BIKE_2))
                .andExpect(jsonPath("$.data.visits[1].placeType").value("CENTER"))
                .andExpect(jsonPath("$.data.visits[1].centerId").value(CENTER_A))
                .andExpect(jsonPath("$.data.visits[1].stock").isEmpty())
                .andExpect(jsonPath("$.data.visits[2].placeType").value("OUTSIDE"))
                .andExpect(jsonPath("$.data.visits[2].origin").value("MANUAL"))
                .andExpect(jsonPath("$.data.visits[2].targetLatitude").value(37.541))
                .andExpect(jsonPath("$.data.visits[2].stock").isEmpty());
    }

    @Test
    @DisplayName("F-FOP-06 · API-FOP-22: 비활성 세션은 빈 방문 목록, 예측 미수신은 isForecastMissing=true, 미등록 기사는 404를 반환한다")
    void routeHandlesInactiveSessionAndMissingDriver() throws Exception {
        mvc.perform(get("/driver/field-ops/route").with(driver(DRIVER_2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.planVersion").value(0))
                .andExpect(jsonPath("$.data.isForecastMissing").value(true))
                .andExpect(jsonPath("$.data.departureAt").isEmpty())
                .andExpect(jsonPath("$.data.visits").isEmpty());

        mvc.perform(get("/driver/field-ops/route").with(driver(MISSING_DRIVER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_NOT_FOUND"));

        mvc.perform(get("/driver/field-ops/route")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(TENANT_MASTER, DRIVER_1)
                                .userTenant(SEOUL)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));

        mvc.perform(get("/driver/field-ops/route")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(DRIVER, DRIVER_1)
                                .userTenant(DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));
    }

    // -------------------------------------------------------------------------
    // F-FOP-06: API-FOP-23 위치 갱신
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-06 기본 1 · API-FOP-23: 최신 위치만 덮어쓰고 오래된 측정 시각은 무시하며 센터 없으면 planVersion은 null이다")
    void locationUpdatesOnlyNewerTimestampAndReturnsPlanVersion() throws Exception {
        jdbc.sql("insert into center_state(center_id, plan_version) values (?, 42)")
                .param(CENTER_A)
                .update();

        mvc.perform(put("/driver/field-ops/location")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"latitude":37.5665,"longitude":126.9780,"measuredAt":"2026-12-28T14:20:00+09:00"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gpsUpdatedAt").value("2026-12-28T14:20:00+09:00"))
                .andExpect(jsonPath("$.data.planVersion").value(42));

        // 더 오래된 시각은 버리고 기존 값을 유지한다
        mvc.perform(put("/driver/field-ops/location")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"latitude":37.1111,"longitude":127.1111,"measuredAt":"2026-12-28T14:19:00+09:00"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.gpsUpdatedAt").value("2026-12-28T14:20:00+09:00"));

        double lat = jdbc.sql("select last_latitude from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Double.class)
                .single();
        assertThat(lat).isEqualTo(37.5665);

        // NF-FOP-02: 비활성 세션 기사는 409 FOP_SESSION_NOT_ACTIVE로 차단하고 위치를 저장하지 않는다
        mvc.perform(put("/driver/field-ops/location")
                        .with(driver(DRIVER_NO_CENTER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"latitude":37.5665,"longitude":126.9780,"measuredAt":"2026-12-28T14:20:00+09:00"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));
        int inactiveGpsCount = jdbc.sql(
                        "select count(*) from driver where driver_id = ? and gps_updated_at is not null")
                .param(DRIVER_NO_CENTER)
                .query(Integer.class)
                .single();
        assertThat(inactiveGpsCount).isZero();

        // 미등록 기사 404 FOP_DRIVER_NOT_FOUND
        mvc.perform(put("/driver/field-ops/location")
                        .with(driver(MISSING_DRIVER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"latitude":37.5665,"longitude":126.9780,"measuredAt":"2026-12-28T14:20:00+09:00"}
                                """))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_NOT_FOUND"));

        // 범위 오류 400
        mvc.perform(put("/driver/field-ops/location")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"latitude":95.0,"longitude":126.9780,"measuredAt":"2026-12-28T14:25:00+09:00"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));
    }

    // -------------------------------------------------------------------------
    // F-FOP-06: API-FOP-24 방문지 건너뛰기
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-06 기본 2·3 · API-FOP-24: 예정 대여소 건너뛰기 시 SKIPPED, 30분 쿨다운, 작업 미배정 해제, 재계산 요청을 기록하고 멱등 응답한다")
    void skipVisitMarksSkippedRecordsCooldownReleasesTasksAndIsIdempotent() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_COLLECT, CENTER_A, STATION_1, "NORMAL_COLLECT", VISIT_1, 3, 1, "AI_TARGET");

        String body = mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_1)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"도로 공사로 진입 불가\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visitId").value(VISIT_1))
                .andExpect(jsonPath("$.data.status").value("SKIPPED"))
                .andExpect(jsonPath("$.data.cooldownExpiresAt").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();

        String firstExpiry =
                json.readTree(body).path("data").path("cooldownExpiresAt").asString();

        // 작업이 미배정(OPEN, visit_id=null, unassigned_reason=COOLDOWN)으로 풀렸는지 확인
        String unassignedReason = jdbc.sql("select unassigned_reason from visit_task where task_id = ?")
                .param(TASK_COLLECT)
                .query(String.class)
                .single();
        assertThat(unassignedReason).isEqualTo("COOLDOWN");
        long recalcSeq = jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query(Long.class)
                .single();
        assertThat(recalcSeq).isEqualTo(1L);

        // 같은 방문 재요청은 200 멱등 응답
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_1)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"도로 공사로 진입 불가\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SKIPPED"))
                .andExpect(jsonPath("$.data.cooldownExpiresAt").value(firstExpiry));
    }

    @Test
    @DisplayName("F-FOP-06 E1 · API-FOP-24: 비활성 세션, 타인·미존재 방문, WORKING·센터·외부 방문, 처리 중 스캔 잔존 방문 건너뛰기를 거절한다")
    void skipVisitRejectsInvalidStatesAndPendingScans() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        insertStationVisit(VISIT_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 3, "PLANNED");
        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_COLLECT", VISIT_2, STATION_2, null);

        // 비활성 세션
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_2)
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));

        // 미존재 방문
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", "0193d4e7-1da0-7fa4-a501-f4c7b1632999")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"사유\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_FOUND"));

        // WORKING 방문
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_1)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_PLANNED"));

        // CENTER 방문(비-대여소)
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_CENTER)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_PLANNED"));

        // D-FOP-35: 처리 중 스캔 잔존 방문
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_2)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"사유\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));
    }

    // -------------------------------------------------------------------------
    // F-FOP-07 + S1: API-FOP-26 정상 회수 · 센터 정상 상차
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-07 기본 1~3 · API-FOP-26: 정상 회수 시 트랜잭션 밖에서 API-RNT-34를 부르고 적재·방문·작업·멱등을 반영한다")
    void pickupNormalCollectCallsRentalOutsideTxAndUpdatesLoadAndVisit() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_COLLECT, CENTER_A, STATION_1, "NORMAL_COLLECT", VISIT_1, 3, 1, "AI_TARGET");

        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenAnswer(inv -> {
                    txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                    return rentalApplied(SCAN_1, false);
                });

        String payload = """
                {
                  "scanId": "%s",
                  "scanType": "NORMAL_COLLECT",
                  "bikeNo": "%s",
                  "visitId": "%s",
                  "stationId": "%s",
                  "deviceLatitude": 37.535,
                  "deviceLongitude": 127.025,
                  "scannedAt": "2026-12-28T14:26:00+09:00"
                }
                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1);

        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scanId").value(SCAN_1))
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").value("NORMAL"))
                .andExpect(jsonPath("$.data.isInspection").value(false))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"))
                .andExpect(jsonPath("$.data.normalLoad").value(3))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.extraCapacity").value(11));

        assertThat(txActiveDuringCall.get()).isFalse();
        ArgumentCaptor<ScanBody> bodyCaptor = ArgumentCaptor.forClass(ScanBody.class);
        verify(rentalClient, times(1)).applyScan(eq(BIKE_1), eq(SCAN_1), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue().scanType()).isEqualTo("COLLECT");
        assertThat(bodyCaptor.getValue().taskId()).isEqualTo(TASK_COLLECT);
        assertThat(bodyCaptor.getValue().taskTenantId()).isEqualTo("001");

        int doneQty = jdbc.sql("select done_qty from visit_task where task_id = ?")
                .param(TASK_COLLECT)
                .query(Integer.class)
                .single();
        assertThat(doneQty).isEqualTo(1);

        // 같은 scanId 동일 요청 재전송 시 rental 재호출 없이 멱등 200
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(3));
        verify(rentalClient, times(1)).applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class));

        // 같은 scanId 다른 자전거는 409 FOP_SCAN_KEY_CONFLICT
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload.replace(BIKE_1, BIKE_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_KEY_CONFLICT"));
    }

    @Test
    @DisplayName("F-FOP-07 기본 3 · A1-2 · API-FOP-26: 점검 수거는 고장 적재로 반영하고 실적에서 제외하며, 센터 상차는 소속 센터만 허용한다")
    void pickupInspectionCollectsAsBrokenAndCenterLoadEnforcesCenterAndInspection() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, true));

        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").value("BROKEN"))
                .andExpect(jsonPath("$.data.isInspection").value(true))
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        // 정상 재배치 실적(collected_qty)은 늘지 않는다
        int collectedQty = jdbc.sql("select collected_qty from visit where visit_id = ?")
                .param(VISIT_1)
                .query(Integer.class)
                .single();
        assertThat(collectedQty).isZero();

        // 타 센터 상차 시도는 409 FOP_CENTER_MISMATCH
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_LOAD","bikeNo":"%s","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_2, BIKE_2, VISIT_CENTER, CENTER_B)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_MISMATCH"));

        // VISIT_1 완료 후 소속 센터 상차에서 rental 점검 거절 시 FAILED(INSPECTION), pending_load 원복
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_1)
                .update();
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_2, "INSPECTION", null));

        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_LOAD","bikeNo":"%s","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_2, BIKE_2, VISIT_CENTER, CENTER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("INSPECTION"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        int pendingLoad = jdbc.sql("select pending_load from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        assertThat(pendingLoad).isZero();
    }

    @Test
    @DisplayName("F-FOP-07 E1·E2 · S1 E2 · API-FOP-26: 타 지자체 자전거, 취소된 방문, 타 방문 작업 중, 15대 한도 초과를 선저장 전에 거절한다")
    void pickupPreValidationRejectsOtherTenantCanceledWorkingLimitExceeded() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        insertStationVisit(VISIT_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");

        // 타 지자체 자전거 403
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"002-000101","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, VISIT_1, STATION_1)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_OTHER_TENANT"));

        // 이전 방문(VISIT_1) 작업 중 상태에서 VISIT_2 스캔 → 409 FOP_OTHER_VISIT_WORKING
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_2, STATION_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_OTHER_VISIT_WORKING"));

        // 취소된 방문 → 409 FOP_VISIT_CANCELED
        jdbc.sql(
                        "update visit set status = 'CANCELED', closed_at = now(), close_reason = 'NOT_NEEDED' where visit_id = ?")
                .param(VISIT_2)
                .update();
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_2, STATION_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_CANCELED"));

        // 15대 한도 초과 → 409 FOP_LOAD_LIMIT_EXCEEDED
        jdbc.sql("update driver set normal_load = 14, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_LOAD_LIMIT_EXCEEDED"));

        verifyNoInteractions(rentalClient);
    }

    // -------------------------------------------------------------------------
    // F-FOP-07 + S1: API-FOP-27 정상 배치 · 미배치 최초 거치 · 센터 정상 하차
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-07 기본 2·3 · A1 · E2 · API-FOP-27: 정상 배치·미배치 최초 거치·센터 정상 하차와 고장·미적재 거절을 처리한다")
    void dockHandlesDeployFirstDockCenterUnloadAndCarriedPreChecks() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_DEPLOY, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_1, 2, 1, "AI_TARGET");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");

        // 고장 자전거 일반 대여소 배치 차단(E2)
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_1, BIKE_2, VISIT_1, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BROKEN_BIKE_NOT_DEPLOYABLE"));

        // 미적재 자전거 차단
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_1, BIKE_3, VISIT_1, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_NOT_CARRIED"));

        // 정상 배치 성공
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));

        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        // 미배치 최초 거치(A1-1): 적재량 불변, taskId=null
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_2, false));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_2, BIKE_3, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.visitId").isEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        // 센터 정상 하차(A1-2)
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_1)
                .update();
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");
        insertCarriedBike("001-000104", DRIVER_1, "NORMAL");
        when(rentalClient.applyScan(eq("001-000104"), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_3, false));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_UNLOAD","bikeNo":"001-000104","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:30:00+09:00"}
                                """.formatted(SCAN_3, VISIT_CENTER, CENTER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"))
                .andExpect(jsonPath("$.data.normalLoad").value(0));
    }

    @Test
    @DisplayName("F-FOP-07 E4·E5·E6 · API-FOP-27: 점검 거절 재분류, 미운영 대여소 방문 취소, 단말 미연결 거절을 처리한다")
    void dockHandlesInspectionReclassifyStationNotOperatingCancelAndDeviceUnlinked() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_DEPLOY, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_1, 2, 1, "AI_TARGET");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");

        // E4: 점검 거절 → normal-1, broken+1, isReclassified=true, loadType=null
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_1, "INSPECTION", null));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("INSPECTION"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.isInspection").value(true))
                .andExpect(jsonPath("$.data.isReclassified").value(true))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        String carriedType = jdbc.sql("select load_type from carried_bike where bike_no = ?")
                .param(BIKE_1)
                .query(String.class)
                .single();
        assertThat(carriedType).isEqualTo("BROKEN");

        // E5: 운영하지 않는 대여소 거절 → PLANNED 방문 CANCELED(STATION_CLOSED) + 작업 취소 + 재계산 요청
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_2, "STATION_NOT_OPERATING", "PAUSED"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_2, BIKE_2, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATION_NOT_OPERATING"))
                .andExpect(jsonPath("$.data.rentalStationStatus").value("PAUSED"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.visitStatus").value("CANCELED"))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        String taskStatus = jdbc.sql("select status from visit_task where task_id = ?")
                .param(TASK_DEPLOY)
                .query(String.class)
                .single();
        assertThat(taskStatus).isEqualTo("CANCELED");
        long recalcSeq = jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                .param(CENTER_A)
                .query(Long.class)
                .single();
        assertThat(recalcSeq).isEqualTo(1L);

        // E6: 미배치 최초 거치 단말 미연결 거절
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_3, "DEVICE_UNLINKED", null));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:29:00+09:00"}
                                """.formatted(SCAN_3, BIKE_3, STATION_2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("DEVICE_UNLINKED"))
                .andExpect(jsonPath("$.data.loadType").isEmpty());
    }

    // -------------------------------------------------------------------------
    // F-FOP-07 A2: API-FOP-28 작업 중 고장 발견
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-07 A2 · API-FOP-28: 트럭 적재 자전거 고장 발견은 고장 적재로 전환하고 대여소 거치 자전거는 적재량을 유지한다")
    void faultFoundReclassifiesCarriedBikeAndKeepsStationBikeLoadUnchanged() throws Exception {
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");

        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        when(rentalClient.reportFault(eq(BIKE_1), eq(SCAN_1), any(FaultBody.class)))
                .thenAnswer(inv -> {
                    txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                    return rentalFaultApplied(SCAN_1);
                });

        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"체인 이탈","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").value("BROKEN"))
                .andExpect(jsonPath("$.data.isReclassified").value(false))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        assertThat(txActiveDuringCall.get()).isFalse();

        // 대여소 거치(비적재) 자전거 고장 발견 → loadType=null, 적재량 불변
        when(rentalClient.reportFault(eq(BIKE_2), eq(SCAN_2), any(FaultBody.class)))
                .thenReturn(rentalFaultApplied(SCAN_2));
        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","stationId":"%s","faultNote":"브레이크 파손","scannedAt":"2026-12-28T14:29:00+09:00"}
                                """.formatted(SCAN_2, BIKE_2, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));
    }

    // -------------------------------------------------------------------------
    // F-FOP-07 기본 4 · E3: API-FOP-29 방문 완료 및 EV-FOP-01 발행
    // -------------------------------------------------------------------------

    @Test
    @DisplayName(
            "F-FOP-07 기본 4 · D-FOP-05·16 · API-FOP-29: 대여소 정상 재배치 완료 시 EV-FOP-01 1회 발행, 멱등 응답, 이관 대기 대여소 자동 이관을 수행한다")
    void completeVisitPublishesEvFop01OnceIsIdempotentAndFinishesPendingTransfer() throws Exception {
        // D-FOP-16: STATION_1을 CENTER_B 권역에 연결하고 is_transfer_pending=true로 설정
        jdbc.sql("insert into region_district(district_code, assign_level) values ('11215', 'DISTRICT')")
                .update();
        jdbc.sql("""
                insert into center_region(region_code, region_level, district_code, center_id)
                values ('11215', 'DISTRICT', '11215', ?)
                """).param(CENTER_B).update();
        jdbc.sql("update station_copy set is_transfer_pending = true where station_id = ?")
                .param(STATION_1)
                .update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        jdbc.sql("update visit set collected_qty = 1, deployed_qty = 3 where visit_id = ?")
                .param(VISIT_1)
                .update();
        insertTask(TASK_DEPLOY, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_1, 3, 1, "AI_TARGET");

        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1).with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.visitId").value(VISIT_1))
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.collectedQty").value(1))
                .andExpect(jsonPath("$.data.deployedQty").value(3))
                .andExpect(jsonPath("$.data.isRelocationCounted").value(true))
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        // 멱등 재호출 시 EV-FOP-01을 중복 발행하지 않는다
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1).with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.isRelocationCounted").value(true));

        List<Map<String, Object>> events = jdbc.sql("""
                select event_type, topic, message_key, tenant_id, payload::text as payload
                  from outbox_event
                 where event_type = 'EV-FOP-01'
                """).query().listOfRows();
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("topic")).isEqualTo("001.field-ops.relocation-completed");
        assertThat(events.getFirst().get("message_key")).isEqualTo(VISIT_1);
        assertThat(events.getFirst().get("tenant_id")).isEqualTo("001");
        JsonNode payload = json.readTree((String) events.getFirst().get("payload"));
        assertThat(payload.path("tenantId").asString()).isEqualTo("001");
        assertThat(payload.path("visitId").asString()).isEqualTo(VISIT_1);
        assertThat(payload.path("stationId").asString()).isEqualTo(STATION_1);
        assertThat(payload.path("deployedQty").asInt()).isEqualTo(3);
        assertThat(payload.path("collectedQty").asInt()).isEqualTo(1);
        assertThat(payload.path("completedAt").asString()).isNotBlank();

        // D-FOP-16: 작업 완료 트리거로 대여소가 새 센터(CENTER_B)로 이관된다
        String newCenter = jdbc.sql("select center_id from station_copy where station_id = ?")
                .param(STATION_1)
                .query(String.class)
                .single();
        boolean pending = jdbc.sql("select is_transfer_pending from station_copy where station_id = ?")
                .param(STATION_1)
                .query(Boolean.class)
                .single();
        assertThat(newCenter).isEqualTo(CENTER_B);
        assertThat(pending).isFalse();
    }

    @Test
    @DisplayName("F-FOP-07 E3 · D-FOP-05 · API-FOP-29: 센터 방문·정상 스캔 0건 방문은 EV-FOP-01을 발행하지 않고 미확정 스캔 잔존·비작업 방문은 거절한다")
    void completeVisitExcludesCenterAndZeroNormalAndRejectsPendingOrNonWorking() throws Exception {
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "WORKING");
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 2, "PLANNED");

        // 센터 방문 완료 → EV-FOP-01 미발행
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_CENTER)
                        .with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isRelocationCounted").value(false));

        // PLANNED 방문 완료 시도 → 409 FOP_VISIT_NOT_WORKING
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1).with(driver(DRIVER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_WORKING"));

        // WORKING 대여소 방문이지만 처리 중 스캔이 남음 → 409 FOP_SCAN_PENDING (E3)
        jdbc.sql("update visit set status = 'WORKING', started_at = now() where visit_id = ?")
                .param(VISIT_1)
                .update();
        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_COLLECT", VISIT_1, STATION_1, null);
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1).with(driver(DRIVER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));

        // 처리 중 스캔 정리 뒤 정상 회수·배치 0건으로 완료 → EV-FOP-01 미발행
        jdbc.sql(
                        "update scan set status = 'FAILED', fail_code = 'STATE_MISMATCH', settled_at = now() where scan_id = ?")
                .param(SCAN_1)
                .update();
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1).with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isRelocationCounted").value(false));

        int eventCount = jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01'")
                .query(Integer.class)
                .single();
        assertThat(eventCount).isZero();
    }

    // -------------------------------------------------------------------------
    // S1 E3 & F-FOP-11 1단계: 무응답 즉시 1회 재확인 · 30초 자동 확인 · D-FOP-29
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("S1 E3 · F-FOP-11 1단계 · D-FOP-29: rental 무응답 시 즉시 1회 재확인하고 미확정은 15초 뒤 자동 확인으로 정리하며 운영 종료 뒤 방문을 닫는다")
    void unresponsiveScanRetriesOnceThenReconcilesAfter15sAndClosesEndedTenantVisit() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");

        // 1·2차 모두 무응답 → HTTP 200 PROCESSING, pending_load=1
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.noResponse("rental-regional", new RuntimeException("timeout")));

        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.loadType").isEmpty())
                .andExpect(jsonPath("$.data.settledAt").isEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.extraCapacity").value(11));

        // 즉시 1회 재시도까지 총 2회 호출 확인
        verify(rentalClient, times(2)).applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class));

        // 생성 15초 미만이면 자동 확인 대상이 아님
        assertThat(reconcilePendingScans.execute()).isZero();

        // 지자체 운영 종료 반영(D-FOP-29) 및 created_at 20초 과거 설정 후 자동 확인 실행
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id = ?")
                .param(SCAN_1)
                .update();
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));

        assertThat(reconcilePendingScans.execute()).isEqualTo(1);

        // 스캔 확정, check_count=1, pending_load=0, normal_load+1, closure_handover 등록, 방문 자동 DONE + EV-FOP-01
        assertThat(jdbc.sql("select status from scan where scan_id = ?")
                        .param(SCAN_1)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("select check_count from scan where scan_id = ?")
                        .param(SCAN_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select pending_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from closure_handover where closure_applied_no = 5 and bike_no = ?")
                        .param(BIKE_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_1)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_1)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_ENDED");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01' and message_key = ?")
                        .param(VISIT_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("API 명세서 3.4: rental 400/409 오류 응답은 재시도 없이 처리 중으로 유지한다")
    void rental4xxKeepsProcessingWithoutRetry() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 409, "RNT_REQUEST_CONFLICT"));

        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        verify(rentalClient, times(1)).applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class));
    }

    // -------------------------------------------------------------------------
    // 2-스레드 PostgreSQL 동시성 테스트
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("NF-FOP-05 동시성: 적재 14대에서 동시 정상 회수 2건이 오면 1건만 확정되고 1건은 FOP_LOAD_LIMIT_EXCEEDED로 거절된다")
    void concurrentPickupAt14LoadAllowsOnlyOne() throws Exception {
        jdbc.sql("update driver set normal_load = 13, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_2, false));

        List<Integer> statuses = runConcurrently(List.of(
                () -> mvc.perform(post("/driver/field-ops/scans/pickup")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                        """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post("/driver/field-ops/scans/pickup")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                        """.formatted(SCAN_2, BIKE_2, VISIT_1, STATION_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        int normalLoad = jdbc.sql("select normal_load from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        int pendingLoad = jdbc.sql("select pending_load from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        assertThat(normalLoad).isEqualTo(14);
        assertThat(pendingLoad).isZero();
    }

    @Test
    @DisplayName("D-FOP-14 동시성: 같은 PROCESSING 스캔의 기사 재전송과 30초 자동 확인이 동시에 돌아도 적재량은 한 번만 늘어난다")
    void concurrentRetryAndReconcileSettlesPendingScanExactlyOnce() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        jdbc.sql("update driver set pending_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_COLLECT", VISIT_1, STATION_1, null);
        jdbc.sql("update scan set created_at = now() - interval '30 seconds' where scan_id = ?")
                .param(SCAN_1)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));

        runConcurrently(List.of(
                () -> {
                    mvc.perform(post("/driver/field-ops/scans/pickup")
                                    .with(driver(DRIVER_1))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("""
                                            {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                            """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                            .andExpect(status().isOk())
                            .andExpect(jsonPath("$.data.status").value("CONFIRMED"));
                    return 1;
                },
                () -> reconcilePendingScans.execute()));

        int normalLoad = jdbc.sql("select normal_load from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        int pendingLoad = jdbc.sql("select pending_load from driver where driver_id = ?")
                .param(DRIVER_1)
                .query(Integer.class)
                .single();
        int collectedQty = jdbc.sql("select collected_qty from visit where visit_id = ?")
                .param(VISIT_1)
                .query(Integer.class)
                .single();
        assertThat(normalLoad).isEqualTo(3);
        assertThat(pendingLoad).isZero();
        assertThat(collectedQty).isEqualTo(1);
    }

    @Test
    @DisplayName("D-FOP-35 동시성: 첫 스캔과 방문지 건너뛰기가 동시에 와도 방문 SKIPPED와 스캔 CONFIRMED가 함께 남지 않는다")
    void concurrentScanAndSkipMaintainVisitConsistency() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));

        List<Integer> statuses = runConcurrently(List.of(
                () -> mvc.perform(post("/driver/field-ops/scans/pickup")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("""
                                        {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                        """.formatted(SCAN_1, BIKE_1, VISIT_1, STATION_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_1)
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"reason\":\"진입 불가\"}"))
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        String visitStatus = jdbc.sql("select status from visit where visit_id = ?")
                .param(VISIT_1)
                .query(String.class)
                .single();
        int confirmedScans = jdbc.sql("select count(*) from scan where visit_id = ? and status = 'CONFIRMED'")
                .param(VISIT_1)
                .query(Integer.class)
                .single();
        if ("SKIPPED".equals(visitStatus)) {
            assertThat(confirmedScans).isZero();
        } else {
            assertThat(visitStatus).isEqualTo("WORKING");
            assertThat(confirmedScans).isEqualTo(1);
        }
    }

    @Test
    @DisplayName("D-FOP-05 동시성: 대여소 작업 완료가 동시에 2번 요청돼도 EV-FOP-01은 정확히 1건만 기록된다")
    void concurrentCompleteVisitPublishesEvFop01Once() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        jdbc.sql("update visit set deployed_qty = 2 where visit_id = ?")
                .param(VISIT_1)
                .update();

        List<Integer> statuses = runConcurrently(List.of(
                () -> mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1)
                                .with(driver(DRIVER_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_1)
                                .with(driver(DRIVER_1)))
                        .andReturn()
                        .getResponse()
                        .getStatus()));

        assertThat(statuses).containsExactly(200, 200);
        int events = jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01' and message_key = ?")
                .param(VISIT_1)
                .query(Integer.class)
                .single();
        assertThat(events).isEqualTo(1);
    }

    // -------------------------------------------------------------------------
    // 추가 예외·계약·경계 검증 (독립 검토 반영)
    // -------------------------------------------------------------------------

    @Test
    @DisplayName("F-FOP-06 · API-FOP-22 · ERD 3.12: 만료 계획이나 이전 policy_seq의 truck_target은 targetStock을 null로 반환한다")
    void routeOmitsTargetStockWhenPlanExpiredOrPolicySeqStale() throws Exception {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        jdbc.sql("""
                insert into ai_plan(center_id, ai_plan_id, policy_seq, policy_id, window_start, window_end, source, received_at)
                values (:centerId, 'plan-1', 10, 'pol-1', :start, :end, 'EVENT', :received)
                """)
                .param("centerId", CENTER_A)
                .param("start", now.minusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("end", now.plusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("received", now.minusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into center_state(center_id, current_ai_plan_id, last_policy_seq, plan_version, plan_confirmed_at)
                values (:centerId, 'plan-1', 12, 50, :confirmedAt)
                """)
                .param("centerId", CENTER_A)
                .param("confirmedAt", now.minusMinutes(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        jdbc.sql("""
                insert into truck_target(station_id, center_id, ai_plan_id, policy_seq, policy_id, direction, target_stock, valid_from, valid_until, source)
                values (:stationId, :centerId, 'plan-1', 11, 'pol-1', 'DEPLOY', 8, :validFrom, :validUntil, 'TARGET')
                """)
                .param("stationId", STATION_1)
                .param("centerId", CENTER_A)
                .param("validFrom", now.minusMinutes(2), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("validUntil", now.plusMinutes(8), Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");

        // policy_seq(11) < center_state.last_policy_seq(12) → 목표 누락 → targetStock=null
        mvc.perform(get("/driver/field-ops/route").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isForecastMissing").value(false))
                .andExpect(jsonPath("$.data.visits[0].stock.targetStock").isEmpty());

        // ai_plan이 만료되면 policy_seq가 일치해도 targetStock=null, isForecastMissing=true
        jdbc.sql("update truck_target set policy_seq = 12 where station_id = ?")
                .param(STATION_1)
                .update();
        jdbc.sql("update ai_plan set window_start = :s, window_end = :e where center_id = :c and ai_plan_id = 'plan-1'")
                .param("s", now.minusHours(3), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("e", now.minusHours(1), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("c", CENTER_A)
                .update();

        mvc.perform(get("/driver/field-ops/route").with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isForecastMissing").value(true))
                .andExpect(jsonPath("$.data.visits[0].stock.targetStock").isEmpty());
    }

    @Test
    @DisplayName(
            "S1 E2 · F-FOP-07 E1·E2 · API-FOP-26·27·28·29: 비활성 세션, 미존재·장소 불일치 방문, 처리 중 중복 자전거, 타 방문 처리 중 스캔, 길이 초과, FIRST_DOCK 적재 자전거를 거절한다")
    void scanEndpointsRejectSessionInactiveVisitNotFoundPendingBikePendingOtherVisitAndCarriedFirstDock()
            throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertStationVisit(VISIT_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");

        // 비활성 세션(DRIVER_2) 스캔 3종 모두 409 FOP_SESSION_NOT_ACTIVE
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_3, VISIT_1, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_2, BIKE_3, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));
        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"고장","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_3, BIKE_3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));

        // 미존재·장소 불일치 방문 → 404 FOP_VISIT_NOT_FOUND
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_3, VISIT_1, STATION_2)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_FOUND"));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", "0193d4e7-1da0-7fa4-a501-f4c7b1632999")
                        .with(driver(DRIVER_1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_FOUND"));

        // FIRST_DOCK에 적재 중 정상·고장 자전거 거절
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_1, STATION_1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_2, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BROKEN_BIKE_NOT_DEPLOYABLE"));

        // 41자 초과 stationId → 400 FOP_INVALID_INPUT (409 오매핑 방지)
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_3, "a".repeat(41))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        // VISIT_1에 PROCESSING 스캔이 남아 있을 때:
        // ① 같은 자전거 다른 scanId → 409 FOP_BIKE_SCAN_PENDING
        // ② 다른 PLANNED 방문(VISIT_2) 스캔 → 409 FOP_OTHER_VISIT_WORKING (uq_visit_working 위반 방지)
        // ③ 다른 대여소 FIRST_DOCK → 409 FOP_OTHER_VISIT_WORKING
        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_3, "NORMAL_COLLECT", VISIT_1, STATION_1, null);
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_2, BIKE_3, VISIT_1, STATION_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"001-000109","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_2, VISIT_2, STATION_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_OTHER_VISIT_WORKING"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FIRST_DOCK","bikeNo":"001-000109","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_2, STATION_2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_OTHER_VISIT_WORKING"));

        verifyNoInteractions(rentalClient);
    }

    @Test
    @DisplayName(
            "F-FOP-07 E1·E4·E5·A1·A2 · API-FOP-26·27·28: rental 거절 코드, CENTER_UNLOAD 점검 재분류·타센터·고장 거절, WORKING 방문 미운영 유지, FAULT_FOUND 거절·충돌을 처리한다")
    void scanHandlesRentalRejectCodesCenterUnloadAndFaultFoundExceptions() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");

        // F-FOP-07 E1: rental STATE_MISMATCH → 200 status=FAILED, pending_load 원복
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_1, "STATE_MISMATCH", null));
        mvc.perform(post("/driver/field-ops/scans/pickup")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_COLLECT","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:26:00+09:00"}
                                """.formatted(SCAN_1, BIKE_3, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.loadType").isEmpty());

        // 이미 WORKING인 방문에서 STATION_NOT_OPERATING 거절 시 방문을 취소하지 않고 WORKING 유지
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_2, "STATION_NOT_OPERATING", "CLOSED"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"NORMAL_DEPLOY","bikeNo":"%s","visitId":"%s","stationId":"%s","scannedAt":"2026-12-28T14:27:00+09:00"}
                                """.formatted(SCAN_2, BIKE_1, VISIT_1, STATION_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.rentalStationStatus").value("CLOSED"))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));

        // VISIT_1 완료 후 CENTER_UNLOAD 예외 3종: 타 센터(FOP_CENTER_MISMATCH), 고장 자전거(FOP_BIKE_NOT_CARRIED), 점검
        // 거절(isReclassified=true)
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_1)
                .update();
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_UNLOAD","bikeNo":"%s","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_3, BIKE_1, VISIT_CENTER, CENTER_B)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_MISMATCH"));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_UNLOAD","bikeNo":"%s","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:28:00+09:00"}
                                """.formatted(SCAN_3, BIKE_2, VISIT_CENTER, CENTER_A)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_NOT_CARRIED"));

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_3, "INSPECTION", null));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"CENTER_UNLOAD","bikeNo":"%s","visitId":"%s","centerId":"%s","scannedAt":"2026-12-28T14:29:00+09:00"}
                                """.formatted(SCAN_3, BIKE_1, VISIT_CENTER, CENTER_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("INSPECTION"))
                .andExpect(jsonPath("$.data.isReclassified").value(true))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(2));

        // FAULT_FOUND 예외: 타 지자체 403, rental 거절 200 FAILED, 동일 scanId 다른 내용 409 FOP_SCAN_KEY_CONFLICT
        String faultScanId = "0193d4e7-1da0-7fa4-a501-f4c7b1632140";
        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"002-000101","faultNote":"고장","scannedAt":"2026-12-28T14:30:00+09:00"}
                                """.formatted(faultScanId)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_OTHER_TENANT"));

        when(rentalClient.reportFault(eq(BIKE_3), eq(faultScanId), any(FaultBody.class)))
                .thenReturn(json.valueToTree(Map.of(
                        "data",
                        Map.of(
                                "scanId",
                                faultScanId,
                                "result",
                                "REJECTED",
                                "rejectCode",
                                "BIKE_NOT_REGISTERED",
                                "isFinal",
                                true))));
        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"고장","scannedAt":"2026-12-28T14:30:00+09:00"}
                                """.formatted(faultScanId, BIKE_3)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("BIKE_NOT_REGISTERED"))
                .andExpect(jsonPath("$.data.loadType").isEmpty());

        mvc.perform(post("/driver/field-ops/scans/fault-found")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"다른 내용","scannedAt":"2026-12-28T14:30:00+09:00"}
                                """.formatted(faultScanId, BIKE_3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_KEY_CONFLICT"));
    }

    @Test
    @DisplayName("F-FOP-11 1단계 E1 · 지연 실패·재분류·고장 발견: 자동 확인 중 무응답 건은 PROCESSING 유지 후 후속 건을 계속 처리한다")
    void reconcilePendingScansHandlesUnresponsiveFailureReclassifyAndFaultFound() throws Exception {
        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        jdbc.sql("update driver set pending_load = 2 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        // 1) 무응답 스캔(SCAN_1) → PROCESSING 유지 + check_count=1, 후속 건 계속 처리(E1)
        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_COLLECT", VISIT_1, STATION_1, null);
        // 2) 지연 거치 INSPECTION 거절(SCAN_2) → FAILED + normal-1, broken+1, isReclassified=true
        insertPendingScan(SCAN_2, DRIVER_1, SESSION_1, BIKE_2, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        // 3) 지연 수거 FAILED(SCAN_3) → FAILED + pending_load-1 원복
        insertPendingScan(SCAN_3, DRIVER_1, SESSION_1, BIKE_3, "NORMAL_COLLECT", VISIT_1, STATION_1, null);
        // 4) 지연 고장 발견(SCAN_4) → CONFIRMED
        String faultScanId = "0193d4e7-1da0-7fa4-a501-f4c7b1632145";
        jdbc.sql("""
                insert into scan(scan_id, driver_id, session_id, bike_no, scan_type, status, fault_note, scanned_at, created_at)
                values (?, ?, ?, '001-000105', 'FAULT_FOUND', 'PROCESSING', '페달 파손', now(), now() - interval '20 seconds')
                """).params(faultScanId, DRIVER_1, SESSION_1).update();
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id in (?, ?, ?)")
                .params(SCAN_1, SCAN_2, SCAN_3)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.noResponse("rental-regional", new RuntimeException("timeout")));
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_2, "INSPECTION", null));
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_3, "STATE_MISMATCH", null));
        when(rentalClient.reportFault(eq("001-000105"), eq(faultScanId), any(FaultBody.class)))
                .thenReturn(rentalFaultApplied(faultScanId));

        assertThat(reconcilePendingScans.execute()).isEqualTo(3);

        assertThat(jdbc.sql("select status from scan where scan_id = ?")
                        .param(SCAN_1)
                        .query(String.class)
                        .single())
                .isEqualTo("PROCESSING");
        assertThat(jdbc.sql("select check_count from scan where scan_id = ?")
                        .param(SCAN_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select is_reclassified from scan where scan_id = ?")
                        .param(SCAN_2)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select status from scan where scan_id = ?")
                        .param(SCAN_3)
                        .query(String.class)
                        .single())
                .isEqualTo("FAILED");
        assertThat(jdbc.sql("select status from scan where scan_id = ?")
                        .param(faultScanId)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
        // 초기 normal=2, broken=1, pending=2 → SCAN_2 재분류(normal=1, broken=2), SCAN_3 실패(pending=1), SCAN_1 유지(pending=1)
        assertThat(jdbc.sql("select normal_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select broken_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("select pending_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("S1 E2 동시성: 서로 다른 두 기사가 같은 scanId로 동시 요청하면 한 건은 성공하고 다른 한 건은 409 FOP_SCAN_KEY_CONFLICT로 거절된다")
    void concurrentDuplicateScanIdAcrossDriversReturnsScanKeyConflict() throws Exception {
        String session2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632102";
        activateSession(DRIVER_2, session2, CENTER_A);
        when(rentalClient.reportFault(any(), eq(SCAN_1), any(FaultBody.class))).thenReturn(rentalFaultApplied(SCAN_1));

        List<String> outcomes = runConcurrently(List.of(
                () -> {
                    var res = mvc.perform(post("/driver/field-ops/scans/fault-found")
                                    .with(driver(DRIVER_1))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("""
                                            {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"고장1","scannedAt":"2026-12-28T14:26:00+09:00"}
                                            """.formatted(SCAN_1, BIKE_1)))
                            .andReturn()
                            .getResponse();
                    return res.getStatus() == 200
                            ? "200"
                            : json.readTree(res.getContentAsString())
                                    .path("code")
                                    .asString();
                },
                () -> {
                    var res = mvc.perform(post("/driver/field-ops/scans/fault-found")
                                    .with(driver(DRIVER_2))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content("""
                                            {"scanId":"%s","scanType":"FAULT_FOUND","bikeNo":"%s","faultNote":"고장2","scannedAt":"2026-12-28T14:26:00+09:00"}
                                            """.formatted(SCAN_1, BIKE_2)))
                            .andReturn()
                            .getResponse();
                    return res.getStatus() == 200
                            ? "200"
                            : json.readTree(res.getContentAsString())
                                    .path("code")
                                    .asString();
                }));

        assertThat(outcomes).containsExactlyInAnyOrder("200", "FOP_SCAN_KEY_CONFLICT");
    }

    @Test
    @DisplayName("ERD 3.26 · D-FOP-29: 운영 종료 반영 뒤 지연 확정된 거치·센터 하차는 WAITING 인계 행만 삭제하고 PROCESSING 행은 유지한다")
    void reconcileDelayedDockAndUnloadDeletesWaitingClosureHandoverButPreservesProcessing() {
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql("update driver set normal_load = 2, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        String session2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632102";
        activateSession(DRIVER_2, session2, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 0 where driver_id = ?")
                .param(DRIVER_2)
                .update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        insertCenterVisit(VISIT_CENTER, DRIVER_2, session2, CENTER_A, 1, "PLANNED");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_2, "NORMAL");
        insertCarriedBike(BIKE_3, DRIVER_1, "NORMAL");

        // BIKE_1·BIKE_2는 WAITING 인계 행, BIKE_3는 중앙 MASTER가 이미 PROCESSING 중인 인계 행
        jdbc.sql("""
                insert into closure_handover(closure_applied_no, bike_no, driver_id, load_type, status)
                values (5, ?, ?, 'NORMAL', 'WAITING'),
                       (5, ?, ?, 'NORMAL', 'WAITING')
                """).params(BIKE_1, DRIVER_1, BIKE_2, DRIVER_2).update();
        jdbc.sql("""
                insert into closure_handover(
                    closure_applied_no, bike_no, driver_id, load_type, status,
                    center_id, evidence_memo, confirmed_by, confirmed_at, action, unload_request_id)
                values (5, ?, ?, 'NORMAL', 'PROCESSING', ?, '현장 인계 확인', 'central-master-1', now(), 'UNLOAD', 'unload-req-1')
                """).params(BIKE_3, DRIVER_1, CENTER_A).update();

        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        insertPendingScan(SCAN_2, DRIVER_2, session2, BIKE_2, "CENTER_UNLOAD", VISIT_CENTER, null, CENTER_A);
        insertPendingScan(SCAN_3, DRIVER_1, SESSION_1, BIKE_3, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id in (?, ?, ?)")
                .params(SCAN_1, SCAN_2, SCAN_3)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_2, false));
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_3, false));

        assertThat(reconcilePendingScans.execute()).isEqualTo(3);

        // WAITING 인계 행(BIKE_1, BIKE_2)은 삭제, PROCESSING 인계 행(BIKE_3)은 보존
        assertThat(jdbc.sql("select count(*) from closure_handover where closure_applied_no = 5 and bike_no in (?, ?)")
                        .params(BIKE_1, BIKE_2)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select status from closure_handover where closure_applied_no = 5 and bike_no = ?")
                        .param(BIKE_3)
                        .query(String.class)
                        .single())
                .isEqualTo("PROCESSING");

        // 마지막 스캔 정리로 VISIT_1이 DONE(TENANT_ENDED)으로 닫히고 EV-FOP-01이 1회 발행된다
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_1)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01' and message_key = ?")
                        .param(VISIT_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("ERD 3.26: 운영 종료 반영 뒤 지연 점검 거절·고장 발견으로 고장 재분류되면 WAITING 인계 행의 load_type도 BROKEN으로 맞춘다")
    void reconcileDelayedReclassificationSyncsWaitingClosureHandoverToBroken() {
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        jdbc.sql("""
                insert into closure_handover(closure_applied_no, bike_no, driver_id, load_type, status)
                values (5, ?, ?, 'NORMAL', 'WAITING'),
                       (5, ?, ?, 'NORMAL', 'WAITING')
                """).params(BIKE_1, DRIVER_1, BIKE_2, DRIVER_1).update();

        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        jdbc.sql("""
                insert into scan(scan_id, driver_id, session_id, bike_no, scan_type, status, fault_note, scanned_at, created_at)
                values (?, ?, ?, ?, 'FAULT_FOUND', 'PROCESSING', '프레임 손상', now(), now() - interval '20 seconds')
                """).params(SCAN_2, DRIVER_1, SESSION_1, BIKE_2).update();
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id = ?")
                .param(SCAN_1)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_1, "INSPECTION", null));
        when(rentalClient.reportFault(eq(BIKE_2), eq(SCAN_2), any(FaultBody.class)))
                .thenReturn(rentalFaultApplied(SCAN_2));

        assertThat(reconcilePendingScans.execute()).isEqualTo(2);

        assertThat(jdbc.sql("select load_type from closure_handover where closure_applied_no = 5 and bike_no = ?")
                        .param(BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("BROKEN");
        assertThat(jdbc.sql("select load_type from closure_handover where closure_applied_no = 5 and bike_no = ?")
                        .param(BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("BROKEN");
    }

    @Test
    @DisplayName(
            "ERD 3.26: 정상 하차 거절로 action='UNLOAD'가 남은 WAITING 인계 행을 고장 재분류하면 action과 unload_request_id를 비워 ck_hand_action을 지킨다")
    void reconcileDelayedReclassificationClearsUnloadActionOnWaitingClosureHandover() {
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        jdbc.sql("""
                insert into closure_handover(
                    closure_applied_no, bike_no, driver_id, load_type, status,
                    center_id, evidence_memo, confirmed_by, confirmed_at,
                    action, unload_request_id, last_reject_code)
                values (5, ?, ?, 'NORMAL', 'WAITING', ?, '이전 하차 시도', 'central-master-1', now(), 'UNLOAD', 'unload-req-1', 'STATE_MISMATCH'),
                       (5, ?, ?, 'NORMAL', 'WAITING', ?, '이전 하차 시도', 'central-master-1', now(), 'UNLOAD', 'unload-req-2', 'STATE_MISMATCH')
                """)
                .params(BIKE_1, DRIVER_1, CENTER_A, BIKE_2, DRIVER_1, CENTER_A)
                .update();

        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        jdbc.sql("""
                insert into scan(scan_id, driver_id, session_id, bike_no, scan_type, status, fault_note, scanned_at, created_at)
                values (?, ?, ?, ?, 'FAULT_FOUND', 'PROCESSING', '프레임 손상', now(), now() - interval '20 seconds')
                """).params(SCAN_2, DRIVER_1, SESSION_1, BIKE_2).update();
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id = ?")
                .param(SCAN_1)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_1, "INSPECTION", null));
        when(rentalClient.reportFault(eq(BIKE_2), eq(SCAN_2), any(FaultBody.class)))
                .thenReturn(rentalFaultApplied(SCAN_2));

        assertThat(reconcilePendingScans.execute()).isEqualTo(2);

        for (String bikeNo : List.of(BIKE_1, BIKE_2)) {
            var row = jdbc.sql("""
                    select load_type, action, unload_request_id
                      from closure_handover
                     where closure_applied_no = 5 and bike_no = ?
                    """)
                    .param(bikeNo)
                    .query((rs, idx) -> new Object[] {
                        rs.getString("load_type"), rs.getString("action"), rs.getString("unload_request_id")
                    })
                    .single();
            assertThat(row[0]).isEqualTo("BROKEN");
            assertThat(row[1]).isNull();
            assertThat(row[2]).isNull();
        }
    }

    @Test
    @DisplayName("ERD 3.26: 운영 종료 뒤 지연 거치·하차·재분류는 DONE 인계 행과 다른 종료 번호의 행을 건드리지 않는다")
    void reconcileDelayedDockAndReclassificationPreservesDoneAndOtherClosureAppliedNoRows() {
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql("update driver set normal_load = 2, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        insertStationVisit(VISIT_1, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");

        // BIKE_1: 현재 종료 번호(5)의 DONE 행 + 이전 종료 번호(3)의 WAITING 행
        jdbc.sql("""
                insert into closure_handover(
                    closure_applied_no, bike_no, driver_id, load_type, status,
                    center_id, evidence_memo, confirmed_by, confirmed_at,
                    action, unload_request_id, done_at)
                values (5, ?, ?, 'NORMAL', 'DONE', ?, '인계 완료', 'central-master-1', now(), 'UNLOAD', 'unload-done-1', now())
                """).params(BIKE_1, DRIVER_1, CENTER_A).update();
        jdbc.sql("""
                insert into closure_handover(closure_applied_no, bike_no, driver_id, load_type, status)
                values (3, ?, ?, 'NORMAL', 'WAITING'),
                       (3, ?, ?, 'NORMAL', 'WAITING')
                """).params(BIKE_1, DRIVER_1, BIKE_2, DRIVER_1).update();

        insertPendingScan(SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        insertPendingScan(SCAN_2, DRIVER_1, SESSION_1, BIKE_2, "NORMAL_DEPLOY", VISIT_1, STATION_1, null);
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id in (?, ?)")
                .params(SCAN_1, SCAN_2)
                .update();

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(rentalApplied(SCAN_1, false));
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(rentalRejected(SCAN_2, "INSPECTION", null));

        assertThat(reconcilePendingScans.execute()).isEqualTo(2);

        // 현재 종료 번호(5)의 DONE 행 보존
        assertThat(jdbc.sql("select status from closure_handover where closure_applied_no = 5 and bike_no = ?")
                        .param(BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        // 다른 종료 번호(3)의 WAITING 행은 삭제되지도, load_type이 바뀌지도 않음
        assertThat(jdbc.sql("select status from closure_handover where closure_applied_no = 3 and bike_no = ?")
                        .param(BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("WAITING");
        assertThat(jdbc.sql("select load_type from closure_handover where closure_applied_no = 3 and bike_no = ?")
                        .param(BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("NORMAL");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void activateSession(String driverId, String sessionId, String centerId) {
        jdbc.sql("""
                insert into driver_session(session_id, driver_id, center_id, status, started_at)
                values (?, ?, ?, 'ACTIVE', now())
                """).params(sessionId, driverId, centerId).update();
        jdbc.sql("update driver set active_session_id = ? where driver_id = ?")
                .params(sessionId, driverId)
                .update();
    }

    private void insertStationVisit(
            String visitId,
            String driverId,
            String sessionId,
            String centerId,
            String stationId,
            int seq,
            String status) {
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, plan_version, started_at)
                values (:visitId, :driverId, :sessionId, :centerId, 'STATION', :stationId, :seq, :status, 'AUTO', 10, :startedAt)
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("centerId", centerId)
                .param("stationId", stationId)
                .param("seq", seq)
                .param("status", status)
                .param(
                        "startedAt",
                        "WORKING".equals(status) ? OffsetDateTime.now(KST) : null,
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertCenterVisit(
            String visitId, String driverId, String sessionId, String centerId, int seq, String status) {
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type,
                    visit_seq, status, origin, plan_version, started_at)
                values (:visitId, :driverId, :sessionId, :centerId, 'CENTER', :seq, :status, 'AUTO', 10, :startedAt)
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("centerId", centerId)
                .param("seq", seq)
                .param("status", status)
                .param(
                        "startedAt",
                        "WORKING".equals(status) ? OffsetDateTime.now(KST) : null,
                        Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertOutsideVisit(
            String visitId, String driverId, String sessionId, String centerId, int seq, String status) {
        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type,
                    target_latitude, target_longitude, location_checked_at,
                    visit_seq, status, origin, plan_version)
                values (?, ?, ?, ?, 'OUTSIDE', 37.541, 127.032, now(), ?, ?, 'MANUAL', 10)
                """)
                .params(visitId, driverId, sessionId, centerId, seq, status)
                .update();
    }

    private void insertTask(
            String taskId,
            String centerId,
            String stationId,
            String workType,
            String visitId,
            int assignedQty,
            int priority,
            String appliedRule) {
        jdbc.sql("""
                insert into visit_task(task_id, center_id, station_id, work_type, visit_id, status, assigned_qty, priority, applied_rule, origin)
                values (:taskId, :centerId, :stationId, :workType, :visitId, 'OPEN', :assignedQty, :priority, :appliedRule, 'AUTO')
                """)
                .param("taskId", taskId)
                .param("centerId", centerId)
                .param("stationId", stationId)
                .param("workType", workType)
                .param("visitId", visitId)
                .param("assignedQty", assignedQty)
                .param("priority", priority)
                .param("appliedRule", appliedRule, Types.VARCHAR)
                .update();
    }

    private void insertCarriedBike(String bikeNo, String driverId, String loadType) {
        jdbc.sql("""
                insert into carried_bike(bike_no, driver_id, load_type, loaded_scan_id, loaded_at)
                values (?, ?, ?, ?, now())
                """)
                .params(bikeNo, driverId, loadType, UUID.randomUUID().toString())
                .update();
    }

    private void insertPendingScan(
            String scanId,
            String driverId,
            String sessionId,
            String bikeNo,
            String scanType,
            String visitId,
            String stationId,
            String centerId) {
        jdbc.sql("""
                insert into scan(scan_id, driver_id, session_id, bike_no, scan_type, status,
                    visit_id, station_id, center_id, scanned_at)
                values (:scanId, :driverId, :sessionId, :bikeNo, :scanType, 'PROCESSING',
                    :visitId, :stationId, :centerId, now())
                """)
                .param("scanId", scanId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("bikeNo", bikeNo)
                .param("scanType", scanType)
                .param("visitId", visitId, Types.VARCHAR)
                .param("stationId", stationId, Types.VARCHAR)
                .param("centerId", centerId, Types.VARCHAR)
                .update();
    }

    private JsonNode rentalApplied(String scanId, boolean isInspection) {
        return json.valueToTree(Map.of(
                "data", Map.of("scanId", scanId, "result", "APPLIED", "isFinal", true, "isInspection", isInspection)));
    }

    private JsonNode rentalRejected(String scanId, String rejectCode, String stationStatus) {
        var data = new java.util.HashMap<String, Object>();
        data.put("scanId", scanId);
        data.put("result", "REJECTED");
        data.put("rejectCode", rejectCode);
        data.put("isFinal", true);
        if (stationStatus != null) {
            data.put("stationStatus", stationStatus);
        }
        return json.valueToTree(Map.of("data", data));
    }

    private JsonNode rentalFaultApplied(String scanId) {
        return json.valueToTree(Map.of(
                "data", Map.of("scanId", scanId, "result", "INSPECTION_REQUESTED", "isFinal", true, "setSeq", 1)));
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
