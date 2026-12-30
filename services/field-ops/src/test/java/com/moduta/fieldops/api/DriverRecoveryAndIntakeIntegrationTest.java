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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.fieldops.application.admin.RetryStationTransfers;
import com.moduta.fieldops.application.scan.ReconcilePendingScans;
import com.moduta.fieldops.domain.area.StationTransfers;
import com.moduta.fieldops.infra.client.RentalHttpClient;
import com.moduta.fieldops.infra.client.RentalHttpClient.CenterIntakeBody;
import com.moduta.fieldops.infra.client.RentalHttpClient.RecoveryFailureBody;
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
import java.util.concurrent.TimeUnit;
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
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-08 고장·신고 회수 QR 스캔, 소속 센터 하차·직접 입고(EV-FOP-02), 미발견 보고(EV-FOP-03), F-FOP-11 자동 확인 통합·동시성 검증. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class DriverRecoveryAndIntakeIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String CENTER_B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";
    private static final String DRIVER_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String DRIVER_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String SESSION_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String STATION_1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String STATION_2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String VISIT_STATION = "0193d4e7-1da0-7fa4-a501-f4c7b1632071";
    private static final String VISIT_STATION_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632072";
    private static final String VISIT_CENTER = "0193d4e7-1da0-7fa4-a501-f4c7b1632073";
    private static final String VISIT_OUTSIDE = "0193d4e7-1da0-7fa4-a501-f4c7b1632074";
    private static final String TASK_RECOVER = "0193d4e7-1da0-7fa4-a501-f4c7b1632083";
    private static final String TASK_COLLECT = "0193d4e7-1da0-7fa4-a501-f4c7b1632084";
    private static final String TASK_CENTER_UNLOAD = "0193d4e7-1da0-7fa4-a501-f4c7b1632085";
    private static final String REPORT_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632091";
    private static final String SCAN_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632141";
    private static final String SCAN_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632142";
    private static final String SCAN_3 = "0193d4e7-1da0-7fa4-a501-f4c7b1632143";
    private static final String BIKE_1 = "001-000124";
    private static final String BIKE_2 = "001-000125";
    private static final String BIKE_3 = "001-000126";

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

    @Autowired
    StationTransfers stationTransfers;

    @Autowired
    RetryStationTransfers retryStationTransfers;

    @Autowired
    TransactionTemplate tx;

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
                "not_found_request_key",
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
                values (?, '김기사', 'ACTIVE', 1, ?, 2, 0),
                       (?, '박기사', 'ACTIVE', 1, ?, 0, 0)
                """).params(DRIVER_1, CENTER_A, DRIVER_2, CENTER_A).update();
    }

    @Test
    @DisplayName(
            "F-FOP-08 기본 1~2 · API-FOP-30 · API-FOP-29: 대여소 고장 회수 시 트랜잭션 밖에서 API-RNT-34를 부르고 멱등 재요청과 완료 시 EV-FOP-01 제외를 검증한다")
    void recoverAtStationCallsRentalOutsideTxUpdatesBrokenLoadAndSkipsEvFop01OnComplete() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "체인 파손", "PENDING");

        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenAnswer(inv -> {
                    txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                    return json.readTree("""
                    {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":true,"isFirstDock":false,"stationStatus":null}}
                    """.formatted(SCAN_1));
                });

        String body = json.writeValueAsString(Map.of(
                "scanId", SCAN_1,
                "scanType", "RECOVER",
                "bikeNo", BIKE_1,
                "visitId", VISIT_STATION,
                "stationId", STATION_1,
                "scannedAt", "2026-12-19T14:29:00+09:00"));

        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.scanId").value(SCAN_1))
                .andExpect(jsonPath("$.data.scanType").value("RECOVER"))
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").value("BROKEN"))
                .andExpect(jsonPath("$.data.isInspection").value(true))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"))
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.extraCapacity").value(12));

        assertThat(txActiveDuringCall.get()).isFalse();
        ArgumentCaptor<ScanBody> captor = ArgumentCaptor.forClass(ScanBody.class);
        verify(rentalClient).applyScan(eq(BIKE_1), eq(SCAN_1), captor.capture());
        assertThat(captor.getValue().scanType()).isEqualTo("RECOVER");
        assertThat(captor.getValue().taskId()).isEqualTo(TASK_RECOVER);
        assertThat(captor.getValue().stationId()).isEqualTo(STATION_1);
        assertThat(captor.getValue().centerId()).isNull();

        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("RECOVERED");
        assertThat(jdbc.sql("select load_type from carried_bike where bike_no = ?")
                        .param(BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("BROKEN");
        assertThat(jdbc.sql("select collected_qty from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(Integer.class)
                        .single())
                .isZero();

        // 같은 scanId 재요청은 rental 재호출 없이 확정 결과를 돌려준다.
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));
        verify(rentalClient, times(1)).applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class));

        // 고장 회수만 수행한 대여소 방문 완료는 EV-FOP-01을 발행하지 않는다(D-FOP-05).
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_STATION)
                        .with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.collectedQty").value(0))
                .andExpect(jsonPath("$.data.deployedQty").value(0))
                .andExpect(jsonPath("$.data.isRelocationCounted").value(false));
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-FOP-08 A2 · API-FOP-30: 대여소 밖 수동 회수는 확정 즉시 방문 DONE(MANUAL_RECOVERED)과 재계산 요청을 반영한다")
    void recoverOutsideManualVisitCompletesImmediately() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 1, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "방치 신고", "PENDING");

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));

        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_OUTSIDE,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.loadType").value("BROKEN"))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_OUTSIDE)
                        .query(String.class)
                        .single())
                .isEqualTo("MANUAL_RECOVERED");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_RECOVER)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(1L);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-FOP-08 E1 · S1 E2·E3 · API-FOP-30: 회수 사전 검증 오류, 미발견 PROCESSING 경합, rental 거절 시 적재 원복을 처리한다")
    void recoverValidationErrorsPendingConflictAndRentalReject() throws Exception {
        // 권한 오류(타 역할 / 타 지자체)
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(TENANT_MASTER, DRIVER_1)
                                .userTenant(SEOUL))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(DRIVER, DRIVER_1)
                                .userTenant(DAEJEON))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));

        // 비활성 세션
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));

        activateSession(DRIVER_1, SESSION_1, CENTER_A);

        // 타 지자체 자전거
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId",
                                SCAN_1,
                                "scanType",
                                "RECOVER",
                                "bikeNo",
                                "002-000124",
                                "visitId",
                                VISIT_STATION,
                                "stationId",
                                STATION_1,
                                "scannedAt",
                                "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_OTHER_TENANT"));

        // 방문 불일치 · 취소 방문 · 타 방문 작업 중 · 대상 자전거 아님
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장", "PENDING");

        // 대여소 불일치
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_2,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_FOUND"));

        // 첫 QR 전 취소된 방문 -> FOP_VISIT_CANCELED
        String canceledVisitId = "0193d4e7-1da0-7fa4-a501-f4c7b1632079";
        insertStationVisit(canceledVisitId, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        jdbc.sql(
                        "update visit set status = 'CANCELED', closed_at = now(), close_reason = 'NOT_NEEDED' where visit_id = ?")
                .param(canceledVisitId)
                .update();
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", canceledVisitId,
                                "stationId", STATION_2,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_CANCELED"));

        // 이 방문의 회수 대상 자전거가 아님
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_TASK_BIKE_NOT_FOUND"));

        // 타 방문 작업 중
        insertStationVisit(VISIT_STATION_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 0, "WORKING");
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_OTHER_VISIT_WORKING"));
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_STATION_2)
                .update();

        // 같은 자전거의 PROCESSING 미발견 보고와 경합 차단
        jdbc.sql("""
                insert into not_found_report(not_found_id, request_key, driver_id, visit_id, task_id, bike_no, memo, reported_at, status)
                values ('0193d4e7-1da0-7fa4-a501-f4c7b1632901', 'nf-pending', ?, ?, ?, ?, '주변 확인했으나 없음', now(), 'PROCESSING')
                """).params(DRIVER_1, VISIT_STATION, TASK_RECOVER, BIKE_1).update();
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));
        jdbc.sql("delete from not_found_report").update();

        // 15대 초과 차단
        jdbc.sql("update driver set normal_load = 10, broken_load = 5 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_LOAD_LIMIT_EXCEEDED"));
        jdbc.sql("update driver set normal_load = 2, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();

        verifyNoInteractions(rentalClient);

        // rental 미반영 실패 -> status=FAILED, pending_load 원복, task_bike=PENDING 유지
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"RENTED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.brokenLoad").value(0));

        assertThat(jdbc.sql("select pending_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");

        // 같은 scanId에 다른 자전거 전송 -> FOP_SCAN_KEY_CONFLICT
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_KEY_CONFLICT"));
    }

    @Test
    @DisplayName(
            "F-FOP-08 기본 3~5 · API-FOP-31 · D-FOP-38: 소속 센터 하차는 입고 번호를 선발급해 API-RNT-35 호출 후 EV-FOP-02를 기록하고 고장·정상 적재가 모두 0이면 방문을 완료한다")
    void centerIntakePreIssuesIntakeIdPublishesEvFop02AndClosesVisitWhenBrokenLoadReachesZero() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 0, broken_load = 2 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_CENTER_UNLOAD, CENTER_A, null, "CENTER_UNLOAD", VISIT_CENTER, "OPEN", 2, 0, 2, "AUTO");

        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> {
                    txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                    String intakeId = inv.getArgument(1);
                    return json.readTree("""
                            {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                            """.formatted(intakeId));
                });
        when(rentalClient.applyCenterIntake(eq(BIKE_2), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> {
                    String intakeId = inv.getArgument(1);
                    return json.readTree("""
                            {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                            """.formatted(intakeId));
                });

        // 1번째 고장 자전거 하차 -> brokenLoad 2 -> 1, 센터 방문 WORKING 유지
        String resp1 = mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"))
                .andExpect(jsonPath("$.data.intakeId").isNotEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(txActiveDuringCall.get()).isFalse();
        String intakeId1 = json.readTree(resp1).path("data").path("intakeId").asString();

        ArgumentCaptor<String> idempCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<CenterIntakeBody> bodyCaptor = ArgumentCaptor.forClass(CenterIntakeBody.class);
        verify(rentalClient).applyCenterIntake(eq(BIKE_1), idempCaptor.capture(), bodyCaptor.capture());
        assertThat(idempCaptor.getValue()).isEqualTo(intakeId1);
        assertThat(bodyCaptor.getValue().intakeId()).isEqualTo(intakeId1);
        assertThat(bodyCaptor.getValue().taskTenantId()).isEqualTo("001");
        assertThat(bodyCaptor.getValue().centerId()).isEqualTo(CENTER_A);

        // EV-FOP-02 페이로드·토픽·메시지 키 검증 (bike F-BIK-09 / report F-RPT-07 계약 일치)
        var outboxRow = jdbc.sql("""
                select event_type, schema_version, topic, message_key, tenant_id, payload::text as payload_json
                  from outbox_event
                 where event_type = 'EV-FOP-02' and message_key = ?
                """)
                .param(BIKE_1)
                .query((rs, idx) -> Map.of(
                        "eventType", rs.getString("event_type"),
                        "schemaVersion", String.valueOf(rs.getInt("schema_version")),
                        "topic", rs.getString("topic"),
                        "messageKey", rs.getString("message_key"),
                        "tenantId", rs.getString("tenant_id"),
                        "payload", rs.getString("payload_json")))
                .single();
        assertThat(outboxRow.get("schemaVersion")).isEqualTo("1");
        assertThat(outboxRow.get("topic")).isEqualTo("001.field-ops.center-intake-completed");
        assertThat(outboxRow.get("tenantId")).isEqualTo("001");
        JsonNode evPayload = json.readTree(outboxRow.get("payload"));
        assertThat(evPayload.path("tenantId").asString()).isEqualTo("001");
        assertThat(evPayload.path("intakeId").asString()).isEqualTo(intakeId1);
        assertThat(evPayload.path("bikeNo").asString()).isEqualTo(BIKE_1);
        assertThat(evPayload.path("centerId").asString()).isEqualTo(CENTER_A);
        assertThat(OffsetDateTime.parse(evPayload.path("completedAt").asString()))
                .isNotNull();

        // 2번째 고장 자전거 하차 -> brokenLoad 1 -> 0, 센터 방문 DONE 자동 완료
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:11:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"))
                .andExpect(jsonPath("$.data.brokenLoad").value(0));

        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_CENTER_UNLOAD)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName(
            "F-FOP-08 A3 · E2 · S1 E2·E3 · API-FOP-31: 센터 직접 입고 적재 불변, 적재 자전거 선차단, 타 센터·미적재 거절, rental 거절 시 EV-FOP-02 미발행을 검증한다")
    void directIntakeAndCenterIntakeExceptions() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");

        // 타 센터 거절
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_B,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_MISMATCH"));

        // 정상 적재 자전거에 CENTER_INTAKE 시도 -> FOP_BIKE_NOT_CARRIED
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_NOT_CARRIED"));

        // 트럭에 실려 있는 자전거에 DIRECT_INTAKE 시도 -> 400 선차단
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_2,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        // 대여소 WORKING 방문 잔존 시 DIRECT_INTAKE 차단
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 0, "WORKING");
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_OTHER_VISIT_WORKING"));
        jdbc.sql("update visit set status = 'DONE', closed_at = now() where visit_id = ?")
                .param(VISIT_STATION)
                .update();

        verifyNoInteractions(rentalClient);

        // DIRECT_INTAKE 성공 -> 적재량 불변, source='DIRECT', EV-FOP-02 1건 발행
        when(rentalClient.applyCenterIntake(eq(BIKE_3), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted((String) inv.getArgument(1))));

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.intakeId").isNotEmpty())
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        assertThat(jdbc.sql("select source from intake where bike_no = ?")
                        .param(BIKE_3)
                        .query(String.class)
                        .single())
                .isEqualTo("DIRECT");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // CENTER_INTAKE rental 거절 -> status=FAILED, intake=FAILED, 적재 유지, EV-FOP-02 미발행
        when(rentalClient.applyCenterIntake(eq(BIKE_2), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"IDLE"}}
                        """.formatted((String) inv.getArgument(1))));

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:12:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.brokenLoad").value(1));

        assertThat(jdbc.sql("select status from intake where bike_no = ?")
                        .param(BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("FAILED");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-08 A1 · API-FOP-32: 미발견 보고는 트랜잭션 밖에서 API-RNT-36을 부르고 EV-FOP-03을 기록하며 잔여 작업 유무에 따라 방문을 유지·종료한다")
    void notFoundReportCallsRentalOutsideTxEmitsEvFop03AndClosesVisitWhenNoWorkRemains() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 2, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "분실 신고", "PENDING");
        insertTaskBike(TASK_RECOVER, BIKE_2, null, "점검 대상", "PENDING");

        AtomicBoolean txActiveDuringCall = new AtomicBoolean(true);
        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> {
                    txActiveDuringCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                    String id = inv.getArgument(1);
                    return json.readTree("""
                            {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"LOST","currentStationId":null,"isLongUnrecovered":true}}
                            """.formatted(id));
                });
        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> {
                    String id = inv.getArgument(1);
                    return json.readTree("""
                            {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                            """.formatted(id));
                });

        // 2대 중 1대 미발견 -> 남은 1대가 있어 방문 유지(isVisitClosed=false)
        String resp1 = mvc.perform(
                        post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-key-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"거치대와 주변을 확인했으나 없음\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").isNotEmpty())
                .andExpect(jsonPath("$.data.bikeNo").value(BIKE_1))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.failCode").doesNotExist())
                .andExpect(jsonPath("$.data.isVisitClosed").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(txActiveDuringCall.get()).isFalse();
        String notFoundId1 =
                json.readTree(resp1).path("data").path("notFoundId").asString();

        ArgumentCaptor<RecoveryFailureBody> bodyCaptor = ArgumentCaptor.forClass(RecoveryFailureBody.class);
        verify(rentalClient).reportRecoveryFailure(eq(BIKE_1), eq(notFoundId1), bodyCaptor.capture());
        assertThat(bodyCaptor.getValue().failureReportId()).isEqualTo(notFoundId1);
        assertThat(bodyCaptor.getValue().taskId()).isEqualTo(TASK_RECOVER);
        assertThat(bodyCaptor.getValue().taskTenantId()).isEqualTo("001");

        // EV-FOP-03 payload 검증
        String payloadJson =
                jdbc.sql("""
                select payload::text
                  from outbox_event
                 where event_type = 'EV-FOP-03'
                   and topic = '001.field-ops.work-alert-requested'
                   and message_key = ?
                """).param(notFoundId1).query(String.class).single();
        JsonNode ev = json.readTree(payloadJson);
        assertThat(ev.path("alertType").asString()).isEqualTo("FOP_BIKE_NOT_FOUND");
        assertThat(ev.path("priority").asString()).isEqualTo("NORMAL");
        assertThat(ev.path("targetTenantId").asString()).isEqualTo("001");
        assertThat(ev.path("targetRoles")).hasSize(2);
        assertThat(ev.path("businessId").asString()).isEqualTo(notFoundId1);
        assertThat(ev.path("causeId").asString()).isEqualTo(notFoundId1);
        assertThat(ev.path("params").path("notFoundId").asString()).isEqualTo(notFoundId1);
        assertThat(ev.path("params").path("visitId").asString()).isEqualTo(VISIT_STATION);
        assertThat(ev.path("params").path("driverId").asString()).isEqualTo(DRIVER_1);
        assertThat(ev.path("params").path("bikeNo").asString()).isEqualTo(BIKE_1);
        assertThat(ev.path("params").path("reportId").asString()).isEqualTo(REPORT_1);
        OffsetDateTime occurredAt = OffsetDateTime.parse(ev.path("occurredAt").asString());
        OffsetDateTime validUntil = OffsetDateTime.parse(ev.path("validUntil").asString());
        assertThat(validUntil).isEqualTo(occurredAt.plusHours(24));

        // 2번째 자전거까지 미발견 -> 남은 작업 없어 방문 DONE(ALL_NOT_FOUND), isVisitClosed=true
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-key-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"주변 수색 결과 자전거 미발견\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("ALL_NOT_FOUND");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_RECOVER)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                        .param(CENTER_A)
                        .query(Long.class)
                        .single())
                .isEqualTo(2L);

        // 같은 방문에 정상 작업이 함께 묶여 있으면 고장 회수가 모두 미발견돼도 방문은 유지된다.
        insertStationVisit(VISIT_STATION_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        String recoverTask2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632086";
        insertTask(TASK_COLLECT, CENTER_A, STATION_2, "NORMAL_COLLECT", VISIT_STATION_2, "OPEN", 3, 0, 3, "AUTO");
        insertTask(recoverTask2, CENTER_A, STATION_2, "BROKEN_RECOVER", VISIT_STATION_2, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(recoverTask2, BIKE_3, null, null, "PENDING");
        when(rentalClient.reportRecoveryFailure(eq(BIKE_3), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted((String) inv.getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION_2, BIKE_3)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-key-3")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"대여소 내 고장 자전거 없음 확인\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false));
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION_2)
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
    }

    @Test
    @DisplayName("F-FOP-08 E3·E4 · API-FOP-32: 미발견 예외(이미 회수됨·스캔 처리 중·멱등 충돌), rental 거절, 무응답 1회 재확인과 동일 키 재시도를 검증한다")
    void notFoundExceptionsRentalRejectAndUnresponsiveRetry() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 2, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "RECOVERED");
        insertTaskBike(TASK_RECOVER, BIKE_2, null, "신고2", "PENDING");

        // 메모 5자 미만 -> 400
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"없음\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        // 이미 회수 스캔 완료된 자전거 -> FOP_BIKE_ALREADY_RECOVERED
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-already")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 찾지 못해 보고합니다\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_ALREADY_RECOVERED"));

        // 회수 대상 아님 -> FOP_TASK_BIKE_NOT_FOUND
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_3)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-missing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 찾지 못해 보고합니다\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_TASK_BIKE_NOT_FOUND"));

        // 해당 자전거 PROCESSING 스캔 잔존 -> FOP_BIKE_SCAN_PENDING
        insertPendingScan(
                SCAN_1, DRIVER_1, SESSION_1, BIKE_2, "RECOVER", VISIT_OUTSIDE, TASK_RECOVER, null, null, null);
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-scan-pending")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 찾지 못해 보고합니다\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));
        jdbc.sql("delete from scan where scan_id = ?").param(SCAN_1).update();

        // rental 거절 -> status=FAILED, EV-FOP-03 미발행, task_bike=PENDING 유지
        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true}}
                        """.formatted((String) inv.getArgument(1))));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 찾지 못해 보고합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false));
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03'")
                        .query(Integer.class)
                        .single())
                .isZero();

        // 같은 키에 다른 메모 -> FOP_IDEMPOTENCY_CONFLICT
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-reject")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"다른 내용으로 다시 보냅니다\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_IDEMPOTENCY_CONFLICT"));

        // rental 무응답(2회 실패) -> PROCESSING 유지, 같은 키 재시도로 동일 notFoundId로 확정
        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        String pendingResp = mvc.perform(
                        post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-retry-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"현장에서 찾지 못해 재시도합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String notFoundId =
                json.readTree(pendingResp).path("data").path("notFoundId").asString();

        // 30초 자동 확인은 미발견 보고를 처리하지 않는다(API-FOP-32, ERD 3.23).
        jdbc.sql("update not_found_report set created_at = now() - interval '60 seconds' where not_found_id = ?")
                .param(notFoundId)
                .update();
        assertThat(reconcilePendingScans.execute()).isZero();

        // 같은 키로 재요청하면 같은 notFoundId로 재확인해 REFLECTED로 정리된다.
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_OUTSIDE, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-retry-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 찾지 못해 재시도합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value(notFoundId))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03' and message_key = ?")
                        .param(notFoundId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("S1 E3 · F-FOP-11 1단계 · D-FOP-29: 미확정 회수·입고 스캔은 15초 뒤 자동 확인으로 정리되고 운영 종료 후 closure_handover와 정합을 맞춘다")
    void reconcilePendingRecoverAndIntakeScansAndSyncClosureHandover() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 0, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "BROKEN");
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장", "PENDING");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");

        // 1) RECOVER 무응답 -> PROCESSING 유지
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 503, "UNAVAILABLE"))
                .thenThrow(RemoteCallException.error("rental-regional", 503, "UNAVAILABLE"))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:29:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // 2) CENTER_INTAKE 409 무재시도 -> PROCESSING 유지 (선발급 intakeId 보존)
        when(rentalClient.applyCenterIntake(eq(BIKE_2), any(), any(CenterIntakeBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 409, "RNT_REQUEST_CONFLICT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        // 타 방문 PROCESSING 스캔 임시 완료 처리 없이 DIRECT_INTAKE 대신 먼저 VISIT_STATION은 PROCESSING 스캔 보유 중 ->
        // DRIVER_2로 CENTER_INTAKE PROCESSING 케이스 분리
        activateSession(DRIVER_2, "0193d4e7-1da0-7fa4-a501-f4c7b1632102", CENTER_A);
        jdbc.sql("update driver set broken_load = 1 where driver_id = ?")
                .param(DRIVER_2)
                .update();
        jdbc.sql("update carried_bike set driver_id = ? where bike_no = ?")
                .params(DRIVER_2, BIKE_2)
                .update();
        jdbc.sql("update visit set driver_id = ?, session_id = ? where visit_id = ?")
                .params(DRIVER_2, "0193d4e7-1da0-7fa4-a501-f4c7b1632102", VISIT_CENTER)
                .update();

        String intakePendingResp = mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.intakeId").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String intakeId2 =
                json.readTree(intakePendingResp).path("data").path("intakeId").asString();
        verify(rentalClient, times(1)).applyCenterIntake(eq(BIKE_2), eq(intakeId2), any(CenterIntakeBody.class));

        // 3) DIRECT_INTAKE 무응답 -> PROCESSING 유지 후 15초 뒤 자동 확인으로 적재 불변 + EV-FOP-02 발행
        when(rentalClient.applyCenterIntake(eq(BIKE_3), any(), any(CenterIntakeBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        String directPendingResp = mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_3,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:11:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andExpect(jsonPath("$.data.intakeId").isNotEmpty())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String intakeId3 =
                json.readTree(directPendingResp).path("data").path("intakeId").asString();

        // 운영 종료 반영(closure_applied_no = 7), BIKE_2는 WAITING 인계 행이 있는 상태
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 7,
                       latest_change_no = 7,
                       closure_applied_no = 7,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql("""
                insert into closure_handover(closure_applied_no, bike_no, driver_id, load_type, status)
                values (7, ?, ?, 'BROKEN', 'WAITING')
                """).params(BIKE_2, DRIVER_2).update();

        // 15초 경과 시뮬레이션 후 30초 자동 확인 실행
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id in (?, ?, ?)")
                .params(SCAN_1, SCAN_2, SCAN_3)
                .update();
        int settled = reconcilePendingScans.execute();
        assertThat(settled).isEqualTo(3);

        // 지연 RECOVER 확정 -> closure_handover에 BROKEN WAITING 추가 + 방문 TENANT_ENDED 마감
        assertThat(jdbc.sql("select load_type from closure_handover where closure_applied_no = 7 and bike_no = ?")
                        .param(BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("BROKEN");
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");

        // 지연 CENTER_INTAKE 확정 -> 동일 intakeId로 EV-FOP-02 1건 발행 + WAITING 인계 행 삭제
        assertThat(jdbc.sql("select count(*) from closure_handover where closure_applied_no = 7 and bike_no = ?")
                        .param(BIKE_2)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02' and message_key = ?")
                        .param(BIKE_2)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select status from intake where intake_id = ?")
                        .param(intakeId2)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");

        // 지연 DIRECT_INTAKE 확정 -> 동일 intakeId로 EV-FOP-02 1건 발행 + 적재 불변
        assertThat(jdbc.sql("select status from intake where intake_id = ?")
                        .param(intakeId3)
                        .query(String.class)
                        .single())
                .isEqualTo("CONFIRMED");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02' and message_key = ?")
                        .param(BIKE_3)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("NF-FOP-05 동시성: 적재 14대에서 동시 고장 회수 2건이 오면 1건만 확정되고 1건은 FOP_LOAD_LIMIT_EXCEEDED로 거절된다")
    void concurrentRecoverAt14LoadAllowsOnlyOne() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 10, broken_load = 4 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 2, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, null, null, "PENDING");
        insertTaskBike(TASK_RECOVER, BIKE_2, null, null, "PENDING");

        when(rentalClient.applyScan(any(), any(), any(ScanBody.class))).thenAnswer(inv -> {
            String scanId = inv.getArgument(1);
            return json.readTree("""
                    {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                    """.formatted(scanId));
        });

        List<Integer> statuses = runConcurrently(
                () -> mvc.perform(post("/driver/field-ops/scans/recover")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "scanId", SCAN_1,
                                        "scanType", "RECOVER",
                                        "bikeNo", BIKE_1,
                                        "visitId", VISIT_STATION,
                                        "stationId", STATION_1,
                                        "scannedAt", "2026-12-19T14:29:00+09:00"))))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post("/driver/field-ops/scans/recover")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "scanId", SCAN_2,
                                        "scanType", "RECOVER",
                                        "bikeNo", BIKE_2,
                                        "visitId", VISIT_STATION,
                                        "stationId", STATION_1,
                                        "scannedAt", "2026-12-19T14:29:00+09:00"))))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(jdbc.sql("select broken_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(5);
    }

    @Test
    @DisplayName("D-FOP-14·D-FOP-17 동시성: 같은 PROCESSING 센터 입고의 기사 재전송과 30초 자동 확인이 동시에 돌아도 EV-FOP-02는 정확히 1건만 기록된다")
    void concurrentCenterIntakeRetryAndReconcilePublishesEvFop02Once() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 0, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        String intakeId = "0193d4e7-1da0-7fa4-a501-f4c7b1632888";
        jdbc.sql("""
                insert into intake(intake_id, bike_no, center_id, source, status, driver_id)
                values (?, ?, ?, 'DRIVER_UNLOAD', 'PROCESSING', ?)
                """).params(intakeId, BIKE_1, CENTER_A, DRIVER_1).update();
        insertPendingScan(
                SCAN_1, DRIVER_1, SESSION_1, BIKE_1, "CENTER_INTAKE", VISIT_CENTER, null, null, CENTER_A, intakeId);
        jdbc.sql("update scan set created_at = now() - interval '20 seconds' where scan_id = ?")
                .param(SCAN_1)
                .update();

        when(rentalClient.applyCenterIntake(eq(BIKE_1), eq(intakeId), any(CenterIntakeBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(intakeId)));

        List<Object> results = runConcurrently(
                () -> {
                    var res = mvc.perform(post("/driver/field-ops/scans/center-intake")
                                    .with(driver(DRIVER_1))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(json.writeValueAsString(Map.of(
                                            "scanId", SCAN_1,
                                            "scanType", "CENTER_INTAKE",
                                            "bikeNo", BIKE_1,
                                            "visitId", VISIT_CENTER,
                                            "centerId", CENTER_A,
                                            "scannedAt", "2026-12-19T15:10:00+09:00"))))
                            .andReturn()
                            .getResponse();
                    return Map.of("status", res.getStatus(), "body", res.getContentAsString());
                },
                () -> reconcilePendingScans.execute());

        @SuppressWarnings("unchecked")
        Map<String, Object> resendResponse = (Map<String, Object>) results.get(0);
        assertThat(resendResponse.get("status")).isEqualTo(200);
        assertThat(json.readTree((String) resendResponse.get("body"))
                        .path("data")
                        .path("status")
                        .asString())
                .isEqualTo("CONFIRMED");

        assertThat(jdbc.sql("select broken_load from driver where driver_id = ?")
                        .param(DRIVER_1)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from carried_bike where bike_no = ?")
                        .param(BIKE_1)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("NF-FOP-05 동시성: 같은 자전거의 고장 회수 스캔과 미발견 보고가 동시에 와도 둘 다 확정되지 않는다")
    void concurrentRecoverAndNotFoundAreMutuallyExclusive() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 1, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "PENDING");

        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted((String) inv.getArgument(1))));

        List<Integer> statuses = runConcurrently(
                () -> mvc.perform(post("/driver/field-ops/scans/recover")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsString(Map.of(
                                        "scanId", SCAN_1,
                                        "scanType", "RECOVER",
                                        "bikeNo", BIKE_1,
                                        "visitId", VISIT_OUTSIDE,
                                        "scannedAt", "2026-12-19T14:29:00+09:00"))))
                        .andReturn()
                        .getResponse()
                        .getStatus(),
                () -> mvc.perform(post(
                                        "/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found",
                                        VISIT_OUTSIDE,
                                        BIKE_1)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-race-1")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"현장 수색 결과 자전거 없음\"}"))
                        .andReturn()
                        .getResponse()
                        .getStatus());

        assertThat(statuses.stream().filter(s -> s == 200).count()).isEqualTo(1L);
        assertThat(statuses.stream().filter(s -> s == 404 || s == 409).count()).isEqualTo(1L);
    }

    @Test
    @DisplayName("F-FOP-08 E4 동시성: 같은 Idempotency-Key로 미발견 보고가 동시에 2번 와도 EV-FOP-03은 정확히 1건만 기록된다")
    void concurrentDuplicateNotFoundEmitsEvFop03Once() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 1, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted((String) inv.getArgument(1))));

        List<String> bodies = runConcurrently(
                () -> mvc.perform(post(
                                        "/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found",
                                        VISIT_OUTSIDE,
                                        BIKE_1)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-dup-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"주변 확인했으나 자전거 없음\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString(),
                () -> mvc.perform(post(
                                        "/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found",
                                        VISIT_OUTSIDE,
                                        BIKE_1)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-dup-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"주변 확인했으나 자전거 없음\"}"))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString());

        String id0 =
                json.readTree(bodies.get(0)).path("data").path("notFoundId").asString();
        String id1 =
                json.readTree(bodies.get(1)).path("data").path("notFoundId").asString();
        assertThat(id0).isEqualTo(id1);
        assertThat(jdbc.sql("select count(*) from not_found_report")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("API-FOP-31·32 예외 보강: 비활성 세션·타 지자체·미존재 방문·진행 중 입고/미발견 경합·키 충돌을 거절한다")
    void centerIntakeAndNotFoundAdditionalExceptions() throws Exception {
        // 비활성 세션 -> FOP_SESSION_NOT_ACTIVE (API-FOP-31, API-FOP-32)
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-inactive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"비활성 세션 상태에서 미발견 시도\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SESSION_NOT_ACTIVE"));

        activateSession(DRIVER_1, SESSION_1, CENTER_A);

        // API-FOP-31 타 지자체 자전거 -> FOP_BIKE_OTHER_TENANT
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", "002-000126",
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_OTHER_TENANT"));

        // API-FOP-31 진행 중 intake 존재 -> FOP_BIKE_SCAN_PENDING
        jdbc.sql("""
                insert into intake(intake_id, bike_no, center_id, source, status, driver_id)
                values ('0193d4e7-1da0-7fa4-a501-f4c7b1632899', ?, ?, 'DIRECT', 'PROCESSING', ?)
                """).params(BIKE_3, CENTER_A, DRIVER_2).update();
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));
        jdbc.sql("delete from intake").update();

        // API-FOP-31 동일 scanId 충돌 -> FOP_SCAN_KEY_CONFLICT
        when(rentalClient.applyCenterIntake(eq(BIKE_3), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_3,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk());
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_2,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_KEY_CONFLICT"));

        // API-FOP-32 미존재 방문 -> FOP_VISIT_NOT_FOUND
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-no-visit")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"방문이 없는 경우 미발견 보고\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FOP_VISIT_NOT_FOUND"));

        // API-FOP-32 PROCESSING 미발견 보고 잔존 중 건너뛰기·완료·업무 종료 차단(FOP_SCAN_PENDING)
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "PENDING");
        jdbc.sql("""
                insert into not_found_report(not_found_id, request_key, driver_id, visit_id, task_id, bike_no, memo, reported_at, status)
                values ('0193d4e7-1da0-7fa4-a501-f4c7b1632902', 'nf-other-key', ?, ?, ?, ?, '먼저 진행 중인 미발견 보고', now(), 'PROCESSING')
                """).params(DRIVER_1, VISIT_STATION, TASK_RECOVER, BIKE_1).update();

        // PROCESSING 미발견 보고 잔존 중 건너뛰기·완료·업무 종료 차단(FOP_SCAN_PENDING)
        mvc.perform(post("/driver/field-ops/visits/{visitId}/skip", VISIT_STATION)
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"건너뛰기 시도\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));
        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sessionId", SESSION_1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));
        jdbc.sql("update visit set status = 'WORKING', started_at = now() where visit_id = ?")
                .param(VISIT_STATION)
                .update();
        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_STATION)
                        .with(driver(DRIVER_1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_SCAN_PENDING"));
        jdbc.sql("update visit set status = 'PLANNED', started_at = null where visit_id = ?")
                .param(VISIT_STATION)
                .update();

        // 미배정(visit_id IS NULL) 전환된 작업이어도 미발견 재확인 확정 시 ck_task_closed 위반 없이 CANCELED 마감
        // 최초 요청 키를 잃어 새 키(nf-second-key)와 다른 메모로 다시 요청해도 기존 notFoundId로 재확인해 복구된다.
        jdbc.sql("update visit_task set visit_id = null where task_id = ?")
                .param(TASK_RECOVER)
                .update();
        when(rentalClient.reportRecoveryFailure(
                        eq(BIKE_1), eq("0193d4e7-1da0-7fa4-a501-f4c7b1632902"), any(RecoveryFailureBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"failureReportId":"0193d4e7-1da0-7fa4-a501-f4c7b1632902","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"LOST","currentStationId":null,"isLongUnrecovered":true}}
                        """));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-second-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"앱 재시작 후 새 키로 다시 보고합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value("0193d4e7-1da0-7fa4-a501-f4c7b1632902"))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"));
        assertThat(jdbc.sql("select count(*) from not_found_report")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_RECOVER)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");

        // 복구에 사용한 새 키(nf-second-key)와 원래 키(nf-other-key) 모두 재전송 시 저장된 결과를 반환하고 내용 충돌을 검증한다.
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-second-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"앱 재시작 후 새 키로 다시 보고합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value("0193d4e7-1da0-7fa4-a501-f4c7b1632902"))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-second-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"복구 키에 다른 메모를 보내면 충돌입니다\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_IDEMPOTENCY_CONFLICT"));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-other-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"먼저 진행 중인 미발견 보고\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value("0193d4e7-1da0-7fa4-a501-f4c7b1632902"))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-other-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"원래 키에 다른 메모를 보내도 충돌입니다\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_IDEMPOTENCY_CONFLICT"));
    }

    @Test
    @DisplayName("D-FOP-05 · API-FOP-32 회귀: 비계획 정상 수거가 확정된 WORKING 대여소 방문이 미발견으로 닫힐 때 EV-FOP-01을 발행한다")
    void workingStationVisitWithUnplannedNormalScanClosedByNotFoundEmitsEvFop01() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "WORKING");
        jdbc.sql("update visit set collected_qty = 1 where visit_id = ?")
                .param(VISIT_STATION)
                .update();
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-ev-fop-01")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 고장 자전거를 찾지 못함\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select is_relocation_counted from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01' and message_key = ?")
                        .param(VISIT_STATION)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-08 A3 · D-FOP-19 동시성: 회수 PROCESSING 중 타 기사 직접 입고를 차단하고 회수 확정 뒤에도 적재 자전거 직접 입고를 막는다")
    void crossDriverRecoverBlocksConcurrentAndSubsequentDirectIntake() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        activateSession(DRIVER_2, "0193d4e7-1da0-7fa4-a501-f4c7b1632102", CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 1, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "PENDING");

        CountDownLatch recoverEnteredRental = new CountDownLatch(1);
        CountDownLatch releaseRecover = new CountDownLatch(1);
        when(rentalClient.applyScan(eq(BIKE_1), eq(SCAN_1), any(ScanBody.class)))
                .thenAnswer(inv -> {
                    recoverEnteredRental.countDown();
                    assertThat(releaseRecover.await(5, TimeUnit.SECONDS)).isTrue();
                    return json.readTree("""
                            {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                            """.formatted(SCAN_1));
                });

        var pool = Executors.newSingleThreadExecutor();
        try {
            var recoverFuture = pool.submit(() -> mvc.perform(post("/driver/field-ops/scans/recover")
                            .with(driver(DRIVER_1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "scanId", SCAN_1,
                                    "scanType", "RECOVER",
                                    "bikeNo", BIKE_1,
                                    "visitId", VISIT_OUTSIDE,
                                    "scannedAt", "2026-12-19T14:29:00+09:00"))))
                    .andReturn()
                    .getResponse()
                    .getStatus());

            assertThat(recoverEnteredRental.await(5, TimeUnit.SECONDS)).isTrue();

            // 1) 회수 스캔이 PROCESSING 구간에 머무는 동안 타 기사의 직접 입고는 409 FOP_BIKE_SCAN_PENDING으로 거절된다.
            mvc.perform(post("/driver/field-ops/scans/center-intake")
                            .with(driver(DRIVER_2))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "scanId", SCAN_2,
                                    "scanType", "DIRECT_INTAKE",
                                    "bikeNo", BIKE_1,
                                    "centerId", CENTER_A,
                                    "scannedAt", "2026-12-19T14:29:01+09:00"))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));

            releaseRecover.countDown();
            assertThat(recoverFuture.get(5, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            releaseRecover.countDown();
            pool.shutdownNow();
        }

        // 2) 회수가 확정되어 carried_bike가 생긴 뒤에도 타 기사의 직접 입고는 400 FOP_INVALID_INPUT으로 거절된다.
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_3,
                                "scanType", "DIRECT_INTAKE",
                                "bikeNo", BIKE_1,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T14:29:02+09:00"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        assertThat(jdbc.sql("select count(*) from carried_bike where bike_no = ?")
                        .param(BIKE_1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-FOP-08 A3 · D-FOP-19 동시성: 직접 입고 PROCESSING 중 타 기사 회수 스캔을 차단한다")
    void crossDriverDirectIntakeBlocksConcurrentRecover() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        activateSession(DRIVER_2, "0193d4e7-1da0-7fa4-a501-f4c7b1632102", CENTER_A);
        insertOutsideVisit(VISIT_OUTSIDE, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, null, "BROKEN_RECOVER", VISIT_OUTSIDE, "OPEN", 1, 0, 2, "MANUAL");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "신고", "PENDING");

        CountDownLatch intakeEnteredRental = new CountDownLatch(1);
        CountDownLatch releaseIntake = new CountDownLatch(1);
        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> {
                    intakeEnteredRental.countDown();
                    assertThat(releaseIntake.await(5, TimeUnit.SECONDS)).isTrue();
                    return json.readTree("""
                            {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                            """.formatted(inv.<String>getArgument(1)));
                });

        var pool = Executors.newSingleThreadExecutor();
        try {
            var intakeFuture = pool.submit(() -> mvc.perform(post("/driver/field-ops/scans/center-intake")
                            .with(driver(DRIVER_2))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "scanId", SCAN_2,
                                    "scanType", "DIRECT_INTAKE",
                                    "bikeNo", BIKE_1,
                                    "centerId", CENTER_A,
                                    "scannedAt", "2026-12-19T14:29:00+09:00"))))
                    .andReturn()
                    .getResponse()
                    .getStatus());

            assertThat(intakeEnteredRental.await(5, TimeUnit.SECONDS)).isTrue();

            mvc.perform(post("/driver/field-ops/scans/recover")
                            .with(driver(DRIVER_1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(Map.of(
                                    "scanId", SCAN_1,
                                    "scanType", "RECOVER",
                                    "bikeNo", BIKE_1,
                                    "visitId", VISIT_OUTSIDE,
                                    "scannedAt", "2026-12-19T14:29:01+09:00"))))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("FOP_BIKE_SCAN_PENDING"));

            releaseIntake.countDown();
            assertThat(intakeFuture.get(5, TimeUnit.SECONDS)).isEqualTo(200);
        } finally {
            releaseIntake.countDown();
            pool.shutdownNow();
        }

        assertThat(jdbc.sql("select count(*) from carried_bike where bike_no = ?")
                        .param(BIKE_1)
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName(
            "F-FOP-08 A1 · ERD 3.18 회귀: 미발견 PROCESSING 중 정상 배치가 STATION_NOT_OPERATING으로 거절돼도 방문 취소를 보류하고 미발견 정리 뒤 이어서 취소한다")
    void notFoundProcessingBlocksStationNotOperatingCancelThenCompletesDeferredCancel() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        String deployTaskId = "0193d4e7-1da0-7fa4-a501-f4c7b1632089";
        insertTask(deployTaskId, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_STATION, "OPEN", 1, 0, 3, "AUTO");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");

        // 1) 미발견 보고 무응답 -> PROCESSING 유지
        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));
        String pendingResp = mvc.perform(
                        post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                                .with(driver(DRIVER_1))
                                .header("Idempotency-Key", "nf-station-closed-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"memo\":\"대여소에 고장 자전거가 보이지 않습니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        String notFoundId =
                json.readTree(pendingResp).path("data").path("notFoundId").asString();

        // 2) 같은 방문의 정상 배치가 STATION_NOT_OPERATING으로 거절 -> 미발견 PROCESSING 때문에 방문 취소 보류, task_bike=PENDING 유지
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATION_NOT_OPERATING","isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":"PAUSED"}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "NORMAL_DEPLOY",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:32:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATION_NOT_OPERATING"))
                .andExpect(jsonPath("$.data.visitStatus").value("PLANNED"));

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");

        // 3) 미발견 보고 재시도로 APPLIED 확정 -> task_bike=NOT_FOUND, EV-FOP-03 1건, 보류됐던 STATION_CLOSED 방문 취소 완료
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-station-closed-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"대여소에 고장 자전거가 보이지 않습니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value(notFoundId))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("NOT_FOUND");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03' and message_key = ?")
                        .param(notFoundId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("STATION_CLOSED");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(deployTaskId)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("D-FOP-35 회귀: 권역 변경과 대여소 일시 중지 이관 시 PROCESSING 미발견 보고가 남은 PLANNED 방문은 보호되고 정산 후 업무 종료된다")
    void stationTransfersProtectProcessingNotFoundReportForRegionChangeAndPause() throws Exception {
        // Case 1: 권역 변경 (CENTER_A -> CENTER_B) 중 PROCESSING 미발견 보고 보호
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");
        jdbc.sql("""
                insert into region_district(district_code, assign_level) values ('11215', 'DISTRICT');
                insert into center_region(region_code, region_level, district_code, center_id)
                values ('11215', 'DISTRICT', '11215', :centerB);
                """).param("centerB", CENTER_B).update();

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-transfer-region")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"권역 변경 중 미발견 보고입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        int released = tx.execute(s -> stationTransfers.refresh(List.of(STATION_1), "admin-1"));
        assertThat(released).isZero();
        retryStationTransfers.execute();

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("select is_transfer_pending from station_copy where station_id = ?")
                        .param(STATION_1)
                        .query(Boolean.class)
                        .single())
                .isTrue();

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-transfer-region-retry")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"새 키로 미발견 재확인합니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        retryStationTransfers.execute();
        assertThat(jdbc.sql("select center_id from station_copy where station_id = ?")
                        .param(STATION_1)
                        .query(String.class)
                        .single())
                .isEqualTo(CENTER_B);
        assertThat(jdbc.sql("select is_transfer_pending from station_copy where station_id = ?")
                        .param(STATION_1)
                        .query(Boolean.class)
                        .single())
                .isFalse();

        // Case 2: 대여소 일시 중지(PAUSED) 중 PROCESSING 미발견 보고 보호 후 정산 및 업무 종료
        insertStationVisit(VISIT_STATION_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        String taskRecover2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632088";
        insertTask(taskRecover2, CENTER_A, STATION_2, "BROKEN_RECOVER", VISIT_STATION_2, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(taskRecover2, BIKE_2, REPORT_1, "고장 신고", "PENDING");
        jdbc.sql("update station_copy set status = 'PAUSED' where station_id = ?")
                .param(STATION_2)
                .update();

        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION_2, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-transfer-pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"대여소 중지 중 미발견 보고입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        int releasedPause = tx.execute(s -> stationTransfers.refresh(List.of(STATION_2), null));
        assertThat(releasedPause).isZero();
        retryStationTransfers.execute();
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(taskRecover2, BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION_2, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-transfer-pause")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"대여소 중지 중 미발견 보고입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"));

        mvc.perform(post("/driver/field-ops/sessions/end")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("sessionId", SESSION_1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ENDED"));
    }

    @Test
    @DisplayName("F-FOP-07 E5 · D-FOP-35 회귀: 배치 작업이 없는 PLANNED 방문에서도 보류된 STATION_CLOSED 취소가 ALL_NOT_FOUND보다 우선한다")
    void deferredStationClosedTakesPrecedenceOverAllNotFoundWithoutDeployTask() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        // 별도 NORMAL_DEPLOY 작업 없이 BROKEN_RECOVER 작업 하나만 있는 방문
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-only-recover-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 대상 자전거가 보이지 않음\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATION_NOT_OPERATING","isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":"PAUSED"}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "NORMAL_DEPLOY",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:32:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.visitStatus").value("PLANNED"));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-only-recover-closed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 대상 자전거가 보이지 않음\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("STATION_CLOSED");
    }

    @Test
    @DisplayName("F-FOP-07 E5 · D-FOP-35 회귀: 미발견 보고가 먼저 확정되고 마지막 회수 스캔이 실패해도 보류된 STATION_CLOSED 취소가 실행된다")
    void deferredStationClosedExecutesWhenLastPendingRecoverScanFailsAfterNotFound() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_3, DRIVER_1, "NORMAL");
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 2, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고 1", "PENDING");
        insertTaskBike(TASK_RECOVER, BIKE_2, REPORT_1, "고장 신고 2", "PENDING");

        // 1) A 미발견 보고 PROCESSING, B 회수 스캔 PROCESSING
        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-order-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"자전거 A 미발견 보고입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"RENTED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // 2) C 정상 배치가 STATION_NOT_OPERATING으로 거절 -> A·B 미확정 때문에 방문 취소 보류
        when(rentalClient.applyScan(eq(BIKE_3), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATION_NOT_OPERATING","isFinal":true,"usageStatus":"IN_TRANSIT","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":"PAUSED"}}
                        """.formatted(SCAN_2)));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "NORMAL_DEPLOY",
                                "bikeNo", BIKE_3,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:31:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.visitStatus").value("PLANNED"));

        // 3) A 미발견 보고가 먼저 APPLIED 확정 -> B 회수 스캔이 남아 방문은 PLANNED 유지
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-order-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"자전거 A 미발견 보고입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false));
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("PLANNED");

        // 4) 마지막 미확정 건인 B 회수 스캔이 STATE_MISMATCH로 실패 -> 보류된 STATION_CLOSED 방문 취소 실행
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.visitStatus").value("CANCELED"));

        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("STATION_CLOSED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("API-FOP-31 회귀: 센터 방문에서 CENTER_INTAKE가 먼저 확정된 뒤 남아 있던 CENTER_UNLOAD가 정산되면 센터 방문이 자동 완료된다")
    void deferredCenterAutoCompleteRunsAfterRemainingCenterUnloadSettles() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");

        // 1) CENTER_UNLOAD가 먼저 PROCESSING으로 남음
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNDEPLOYED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_UNLOAD",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:00:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // 2) CENTER_INTAKE가 먼저 APPLIED 확정 -> broken_load=0이지만 CENTER_UNLOAD PROCESSING 때문에 WORKING 유지
        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:00:05+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));

        // 3) 마지막 미확정 스캔인 CENTER_UNLOAD가 정산되면 센터 방문이 DONE으로 자동 완료된다.
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_UNLOAD",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:00:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"));
    }

    @Test
    @DisplayName("API-RNT-35·36 회귀: 응답 번호 불일치·미등록 result·거절 사유 불일치 시 PROCESSING을 유지하고 같은 번호로 재확인해 정산한다")
    void invalidRentalResponsesForIntakeAndNotFoundStayProcessingUntilValidReply() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 0, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");

        // API-RNT-35: 1) intakeId 불일치, 2) 미등록 result, 3) REJECTED인데 rejectCode 누락, 4) APPLIED인데 rejectCode 포함, 5) 정상
        // APPLIED
        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"intakeId":"other-intake-id","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"PENDING","rejectCode":null,"isFinal":false}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"REJECTED","rejectCode":null,"isFinal":true}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":"STATE_MISMATCH","isFinal":true}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));

        String intakePayload = json.writeValueAsString(Map.of(
                "scanId", SCAN_1,
                "scanType", "CENTER_INTAKE",
                "bikeNo", BIKE_1,
                "visitId", VISIT_CENTER,
                "centerId", CENTER_A,
                "scannedAt", "2026-12-19T15:10:00+09:00"));
        for (int attempt = 1; attempt <= 4; attempt++) {
            mvc.perform(post("/driver/field-ops/scans/center-intake")
                            .with(driver(DRIVER_1))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(intakePayload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("PROCESSING"))
                    .andExpect(jsonPath("$.data.brokenLoad").value(1));
        }
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isZero();

        String intakeId = jdbc.sql("select intake_id from scan where scan_id = ?")
                .param(SCAN_1)
                .query(String.class)
                .single();
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(intakePayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.brokenLoad").value(0));

        ArgumentCaptor<String> intakeIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(rentalClient, times(5))
                .applyCenterIntake(eq(BIKE_1), intakeIdCaptor.capture(), any(CenterIntakeBody.class));
        assertThat(intakeIdCaptor.getAllValues()).containsOnly(intakeId);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);

        // API-RNT-36: 1) failureReportId 불일치, 2) 미등록 result, 3) REJECTED인데 rejectCode 누락, 4) APPLIED인데 rejectCode 포함,
        // 5) 정상 APPLIED
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 2, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_2, REPORT_1, "고장 신고", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"failureReportId":"other-report-id","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED"}}
                        """))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"UNKNOWN","rejectCode":null,"isFinal":true}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"REJECTED","rejectCode":"  ","isFinal":true}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":"CONFLICT","isFinal":true}}
                        """.formatted(inv.<String>getArgument(1))))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        for (int attempt = 1; attempt <= 4; attempt++) {
            mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_2)
                            .with(driver(DRIVER_1))
                            .header("Idempotency-Key", "nf-invalid-reply")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"memo\":\"응답 검증 회귀 테스트 메모입니다\"}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value("PROCESSING"));
        }
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("PENDING");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03'")
                        .query(Integer.class)
                        .single())
                .isZero();

        String notFoundId = jdbc.sql("select not_found_id from not_found_report where bike_no = ?")
                .param(BIKE_2)
                .query(String.class)
                .single();
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-invalid-reply")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"응답 검증 회귀 테스트 메모입니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notFoundId").value(notFoundId))
                .andExpect(jsonPath("$.data.status").value("REFLECTED"));

        ArgumentCaptor<String> reportIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(rentalClient, times(5))
                .reportRecoveryFailure(eq(BIKE_2), reportIdCaptor.capture(), any(RecoveryFailureBody.class));
        assertThat(reportIdCaptor.getAllValues()).containsOnly(notFoundId);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03' and message_key = ?")
                        .param(notFoundId)
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName(
            "D-FOP-35 회귀: 운영 종료 반영 뒤 다른 작업이 남은 PLANNED 방문은 미발견 보고 확정 시 DONE/TENANT_ENDED, 실패 시 CANCELED/TENANT_ENDED로 마감한다")
    void tenantEndedPlannedVisitWithOtherTaskClosesDoneOnReflectedNotFoundAndCanceledOnFailedNotFound()
            throws Exception {
        // Case 1: 정상 배치 작업이 함께 있는 PLANNED 방문에서 운영 종료 뒤 미발견 보고가 APPLIED 확정 -> DONE / TENANT_ENDED
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        String deployTask1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632086";
        insertTask(deployTask1, CENTER_A, STATION_1, "NORMAL_DEPLOY", VISIT_STATION, "OPEN", 2, 0, 3, "AUTO");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-tenant-ended-reflected")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"운영 종료 전 미발견 보고 선저장\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // Case 2: 같은 조건에서 실패(REJECTED) 시 CANCELED / TENANT_ENDED로 마감할 두 번째 방문도 함께 준비
        insertStationVisit(VISIT_STATION_2, DRIVER_1, SESSION_1, CENTER_A, STATION_2, 2, "PLANNED");
        String deployTask2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632087";
        String recoverTask2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632088";
        insertTask(deployTask2, CENTER_A, STATION_2, "NORMAL_DEPLOY", VISIT_STATION_2, "OPEN", 1, 0, 3, "AUTO");
        insertTask(recoverTask2, CENTER_A, STATION_2, "BROKEN_RECOVER", VISIT_STATION_2, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(recoverTask2, BIKE_2, REPORT_1, "고장 신고 2", "PENDING");

        when(rentalClient.reportRecoveryFailure(eq(BIKE_2), any(), any(RecoveryFailureBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"RENTED","unrecoveredReason":null,"currentStationId":null,"isLongUnrecovered":false}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION_2, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-tenant-ended-failed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"운영 종료 전 실패 예정 미발견 보고\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // 운영 종료 및 세션 종료 반영(두 방문은 PROCESSING 미발견 보고 때문에 PLANNED 유지)
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql(
                        "update driver_session set status = 'ENDED', ended_at = now(), end_reason = 'TENANT_ENDED' where session_id = ?")
                .param(SESSION_1)
                .update();
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_1)
                .update();

        // 1) APPLIED 확정 -> DONE / TENANT_ENDED, 남은 NORMAL_DEPLOY 작업 DONE, EV-FOP-03 1건, EV-FOP-01 0건
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-tenant-ended-reflected")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"운영 종료 전 미발견 보고 선저장\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_ENDED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_1)
                        .query(String.class)
                        .single())
                .isEqualTo("NOT_FOUND");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(deployTask1)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-03'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01'")
                        .query(Integer.class)
                        .single())
                .isZero();

        // 2) REJECTED 실패 -> CANCELED / TENANT_ENDED, 작업 CANCELED, task_bike RELEASED
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION_2, BIKE_2)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-tenant-ended-failed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"운영 종료 전 실패 예정 미발견 보고\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failCode").value("STATE_MISMATCH"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(true));

        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_STATION_2)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION_2)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_ENDED");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(deployTask2)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(recoverTask2, BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("RELEASED");
    }

    @Test
    @DisplayName(
            "D-FOP-35 회귀: 운영 종료 전에 이미 확정된 미발견 보고가 있더라도 종료 시점 처리 중이던 회수 스캔이 실패하면 PLANNED 방문은 CANCELED/TENANT_ENDED로 마감한다")
    void preClosureReflectedNotFoundDoesNotPreventCancelWhenPostClosureRecoverScanFails() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 2, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고 1", "PENDING");
        insertTaskBike(TASK_RECOVER, BIKE_2, REPORT_1, "고장 신고 2", "PENDING");

        // 1) 운영 종료 전에 자전거 A 미발견 보고 먼저 확정(REFLECTED)
        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-pre-closure-a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"운영 종료 전 확정된 미발견 보고\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false));

        // 2) 자전거 B 회수 스캔 무응답 -> PROCESSING 유지
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"RENTED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        // 3) 지자체 운영 종료 반영(이 시점에 처리 중 미발견 보고는 없고 B의 회수 스캔만 PROCESSING)
        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql(
                        "update driver_session set status = 'ENDED', ended_at = now(), end_reason = 'TENANT_ENDED' where session_id = ?")
                .param(SESSION_1)
                .update();
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_1)
                .update();

        // 4) B 회수 스캔 실패 -> 이전 미발견 확정 이력과 무관하게 PLANNED 방문은 CANCELED / TENANT_ENDED
        mvc.perform(post("/driver/field-ops/scans/recover")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "RECOVER",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.visitStatus").value("CANCELED"));

        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_ENDED");
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_RECOVER)
                        .query(String.class)
                        .single())
                .isEqualTo("CANCELED");
        assertThat(jdbc.sql("select status from task_bike where task_id = ? and bike_no = ?")
                        .params(TASK_RECOVER, BIKE_2)
                        .query(String.class)
                        .single())
                .isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("F-FOP-08 A1 · D-FOP-29·35 회귀: 이모지 메모 문자 수 검증, 보류 미발견 완료 재판정 및 운영 종료 시 TENANT_ENDED 사유 우선순위를 보장한다")
    void memoCodePointValidationDeferredNotFoundDoneAndTenantEndedPriority() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_3, DRIVER_1, "BROKEN");
        insertStationVisit(VISIT_STATION, DRIVER_1, SESSION_1, CENTER_A, STATION_1, 1, "PLANNED");
        insertTask(TASK_RECOVER, CENTER_A, STATION_1, "BROKEN_RECOVER", VISIT_STATION, "OPEN", 1, 0, 2, "AUTO");
        insertTaskBike(TASK_RECOVER, BIKE_1, REPORT_1, "고장 신고", "PENDING");

        // 1) UTF-16 length=5이지만 Unicode 문자 수(char_length)=3인 이모지 메모는 DB CHECK 전에 400 FOP_INVALID_INPUT으로 거절
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-emoji-short")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"\uD83D\uDE00\uD83D\uDE00가\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_INVALID_INPUT"));

        // 2) 활성 테넌트에서 미발견 확정 시 다른 비계획 스캔 PROCESSING으로 보류된 방문 완료가 스캔 실패 뒤 DONE/ALL_NOT_FOUND로 재판정
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"REJECTED","rejectCode":"STATE_MISMATCH","isFinal":true,"usageStatus":"RENTED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));
        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "NORMAL_DEPLOY",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        when(rentalClient.reportRecoveryFailure(eq(BIKE_1), any(), any(RecoveryFailureBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"failureReportId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNRECOVERED","unrecoveredReason":"RECOVERY_FAIL","currentStationId":null,"isLongUnrecovered":true}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/visits/{visitId}/bikes/{bikeNo}/not-found", VISIT_STATION, BIKE_1)
                        .with(driver(DRIVER_1))
                        .header("Idempotency-Key", "nf-deferred-done")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"memo\":\"현장에서 자전거를 찾지 못했습니다\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFLECTED"))
                .andExpect(jsonPath("$.data.isVisitClosed").value(false));

        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "NORMAL_DEPLOY",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_STATION,
                                "stationId", STATION_1,
                                "scannedAt", "2026-12-19T14:30:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"));
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_STATION)
                        .query(String.class)
                        .single())
                .isEqualTo("ALL_NOT_FOUND");

        // 3) 운영 종료가 반영된 WORKING 센터 방문은 마지막 CENTER_INTAKE 확정 시 DONE/TENANT_ENDED로 사유를 기록한다
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 2, "WORKING");
        when(rentalClient.applyCenterIntake(eq(BIKE_3), any(), any(CenterIntakeBody.class)))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenThrow(RemoteCallException.error("rental-regional", 504, "TIMEOUT"))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_3,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PROCESSING"));

        jdbc.sql("""
                update tenant_snapshot
                   set current_status = 'ENDED',
                       applied_no = 5,
                       latest_change_no = 5,
                       closure_applied_no = 5,
                       closure_reflected_at = now()
                 where singleton_id = 1
                """).update();
        jdbc.sql(
                        "update driver_session set status = 'ENDED', ended_at = now(), end_reason = 'TENANT_ENDED' where session_id = ?")
                .param(SESSION_1)
                .update();
        jdbc.sql("update driver set active_session_id = null where driver_id = ?")
                .param(DRIVER_1)
                .update();

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_3,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"));
        assertThat(jdbc.sql("select close_reason from visit where visit_id = ?")
                        .param(VISIT_CENTER)
                        .query(String.class)
                        .single())
                .isEqualTo("TENANT_ENDED");
    }

    @Test
    @DisplayName(
            "F-FOP-08 기본 3~5 · D-FOP-38 · API-FOP-27·31: 정상·고장 동시 적재 센터 방문은 고장 먼저 입고해도 WORKING을 유지하고 두 순서 모두 적재 0이 되면 자동 완료된다")
    void mixedNormalAndBrokenCenterUnloadAutoClosesInEitherOrder() throws Exception {
        // Case 1: 정상 1대 + 고장 1대, CENTER_INTAKE 먼저 -> WORKING 유지 -> 이어서 CENTER_UNLOAD -> DONE 자동 완료
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_CENTER_UNLOAD, CENTER_A, null, "CENTER_UNLOAD", VISIT_CENTER, "OPEN", 1, 0, 2, "AUTO");

        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));
        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_2), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNDEPLOYED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_2)));

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(1))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));

        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_2,
                                "scanType", "CENTER_UNLOAD",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:10+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"));
        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_CENTER_UNLOAD)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");

        // Case 2: 정상 1대 + 고장 1대, CENTER_UNLOAD 먼저 -> WORKING 유지 -> 이어서 CENTER_INTAKE -> DONE 자동 완료
        String visitCenter2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632079";
        String scan4 = "0193d4e7-1da0-7fa4-a501-f4c7b1632144";
        jdbc.sql("update driver set normal_load = 1, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_3, DRIVER_1, "BROKEN");
        insertCenterVisit(visitCenter2, DRIVER_1, SESSION_1, CENTER_A, 2, "PLANNED");

        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_3), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNDEPLOYED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_3)));
        when(rentalClient.applyCenterIntake(eq(BIKE_3), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_3,
                                "scanType", "CENTER_UNLOAD",
                                "bikeNo", BIKE_2,
                                "visitId", visitCenter2,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:20:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.brokenLoad").value(1))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", scan4,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_3,
                                "visitId", visitCenter2,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:20:10+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("DONE"));
    }

    @Test
    @DisplayName("F-FOP-08 기본 5 · D-FOP-38 · API-FOP-29·31: 중간 하차로 고장만 입고하고 정상 적재가 남으면 WORKING을 유지하고 API-FOP-29로 완료한다")
    void midShiftCenterIntakeKeepsWorkingWhenNormalLoadRemainsAndClosesViaCompleteApi() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 2, broken_load = 1 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_1, DRIVER_1, "BROKEN");
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCarriedBike(BIKE_3, DRIVER_1, "NORMAL");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");
        insertTask(TASK_CENTER_UNLOAD, CENTER_A, null, "CENTER_UNLOAD", VISIT_CENTER, "OPEN", 1, 0, 2, "AUTO");

        when(rentalClient.applyCenterIntake(eq(BIKE_1), any(), any(CenterIntakeBody.class)))
                .thenAnswer(inv -> json.readTree("""
                        {"data":{"intakeId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"IN_REPAIR"}}
                        """.formatted(inv.<String>getArgument(1))));

        mvc.perform(post("/driver/field-ops/scans/center-intake")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_INTAKE",
                                "bikeNo", BIKE_1,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));

        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_CENTER_UNLOAD)
                        .query(String.class)
                        .single())
                .isEqualTo("OPEN");

        mvc.perform(post("/driver/field-ops/visits/{visitId}/complete", VISIT_CENTER)
                        .with(driver(DRIVER_1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.normalLoad").value(2))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.isRelocationCounted").value(false));

        assertThat(jdbc.sql("select status from visit_task where task_id = ?")
                        .param(TASK_CENTER_UNLOAD)
                        .query(String.class)
                        .single())
                .isEqualTo("DONE");
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-01'")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("select count(*) from outbox_event where event_type = 'EV-FOP-02'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(1);
    }

    @Test
    @DisplayName(
            "D-FOP-38 · API-FOP-27: CENTER_INTAKE 없이 CENTER_UNLOAD만 수행해 적재가 모두 0이 되어도 센터 방문은 자동 완료되지 않고 WORKING을 유지한다")
    void standaloneCenterUnloadWithoutCenterIntakeKeepsWorkingWhenLoadsReachZero() throws Exception {
        activateSession(DRIVER_1, SESSION_1, CENTER_A);
        jdbc.sql("update driver set normal_load = 1, broken_load = 0 where driver_id = ?")
                .param(DRIVER_1)
                .update();
        insertCarriedBike(BIKE_2, DRIVER_1, "NORMAL");
        insertCenterVisit(VISIT_CENTER, DRIVER_1, SESSION_1, CENTER_A, 1, "PLANNED");

        when(rentalClient.applyScan(eq(BIKE_2), eq(SCAN_1), any(ScanBody.class)))
                .thenReturn(json.readTree("""
                        {"data":{"scanId":"%s","result":"APPLIED","rejectCode":null,"isFinal":true,"usageStatus":"UNDEPLOYED","currentStationId":null,"isInspection":false,"isFirstDock":false,"stationStatus":null}}
                        """.formatted(SCAN_1)));

        mvc.perform(post("/driver/field-ops/scans/dock")
                        .with(driver(DRIVER_1))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of(
                                "scanId", SCAN_1,
                                "scanType", "CENTER_UNLOAD",
                                "bikeNo", BIKE_2,
                                "visitId", VISIT_CENTER,
                                "centerId", CENTER_A,
                                "scannedAt", "2026-12-19T15:10:00+09:00"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.normalLoad").value(0))
                .andExpect(jsonPath("$.data.brokenLoad").value(0))
                .andExpect(jsonPath("$.data.visitStatus").value("WORKING"));
    }

    private <T> List<T> runConcurrently(Callable<T> first, Callable<T> second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var f1 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return first.call();
            });
            var f2 = pool.submit(() -> {
                ready.countDown();
                start.await();
                return second.call();
            });
            ready.await();
            start.countDown();
            return List.of(f1.get(), f2.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private void activateSession(String driverId, String sessionId, String centerId) {
        OffsetDateTime startedAt = dbTime.now().minusSeconds(600).atOffset(KST);
        jdbc.sql("""
                insert into driver_session(session_id, driver_id, center_id, status, started_at)
                values (:sessionId, :driverId, :centerId, 'ACTIVE', :startedAt)
                """)
                .param("sessionId", sessionId)
                .param("driverId", driverId)
                .param("centerId", centerId)
                .param("startedAt", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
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
            int visitSeq,
            String status) {
        OffsetDateTime startedAt = "WORKING".equals(status) ? dbTime.now().atOffset(KST) : null;
        jdbc.sql("""
                insert into visit(
                    visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, plan_version, started_at
                ) values (:visitId, :driverId, :sessionId, :centerId, 'STATION', :stationId, :visitSeq, :status, 'AUTO', 1, :startedAt)
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("centerId", centerId)
                .param("stationId", stationId)
                .param("visitSeq", visitSeq)
                .param("status", status)
                .param("startedAt", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertCenterVisit(
            String visitId, String driverId, String sessionId, String centerId, int visitSeq, String status) {
        OffsetDateTime startedAt = "WORKING".equals(status) ? dbTime.now().atOffset(KST) : null;
        jdbc.sql("""
                insert into visit(
                    visit_id, driver_id, session_id, center_id, place_type,
                    visit_seq, status, origin, plan_version, started_at
                ) values (:visitId, :driverId, :sessionId, :centerId, 'CENTER', :visitSeq, :status, 'AUTO', 1, :startedAt)
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("centerId", centerId)
                .param("visitSeq", visitSeq)
                .param("status", status)
                .param("startedAt", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertOutsideVisit(
            String visitId, String driverId, String sessionId, String centerId, int visitSeq, String status) {
        OffsetDateTime now = dbTime.now().atOffset(KST);
        OffsetDateTime startedAt = "WORKING".equals(status) ? now : null;
        jdbc.sql("""
                insert into visit(
                    visit_id, driver_id, session_id, center_id, place_type,
                    target_latitude, target_longitude, location_checked_at,
                    visit_seq, status, origin, plan_version, started_at
                ) values (:visitId, :driverId, :sessionId, :centerId, 'OUTSIDE', 37.5400000, 127.0300000, :checkedAt, :visitSeq, :status, 'MANUAL', 1, :startedAt)
                """)
                .param("visitId", visitId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("centerId", centerId)
                .param("checkedAt", now, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("visitSeq", visitSeq)
                .param("status", status)
                .param("startedAt", startedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private void insertTask(
            String taskId,
            String centerId,
            String stationId,
            String workType,
            String visitId,
            String status,
            int assignedQty,
            int doneQty,
            int priority,
            String origin) {
        jdbc.sql("""
                insert into visit_task(
                    task_id, center_id, station_id, work_type, visit_id,
                    status, assigned_qty, done_qty, priority, origin
                ) values (:taskId, :centerId, :stationId, :workType, :visitId, :status, :assignedQty, :doneQty, :priority, :origin)
                """)
                .param("taskId", taskId)
                .param("centerId", centerId)
                .param("stationId", stationId, Types.VARCHAR)
                .param("workType", workType)
                .param("visitId", visitId, Types.VARCHAR)
                .param("status", status)
                .param("assignedQty", assignedQty)
                .param("doneQty", doneQty)
                .param("priority", priority)
                .param("origin", origin)
                .update();
    }

    private void insertTaskBike(String taskId, String bikeNo, String reportId, String reportSummary, String status) {
        OffsetDateTime closedAt = "PENDING".equals(status) ? null : dbTime.now().atOffset(KST);
        jdbc.sql("""
                insert into task_bike(task_id, bike_no, report_id, report_summary, status, closed_at)
                values (:taskId, :bikeNo, :reportId, :reportSummary, :status, :closedAt)
                """)
                .param("taskId", taskId)
                .param("bikeNo", bikeNo)
                .param("reportId", reportId, Types.VARCHAR)
                .param("reportSummary", reportSummary, Types.VARCHAR)
                .param("status", status)
                .param("closedAt", closedAt, Types.TIMESTAMP_WITH_TIMEZONE)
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
            String taskId,
            String stationId,
            String centerId,
            String intakeId) {
        jdbc.sql("""
                insert into scan(
                    scan_id, driver_id, session_id, bike_no, scan_type, status,
                    visit_id, task_id, station_id, center_id, intake_id, scanned_at
                ) values (:scanId, :driverId, :sessionId, :bikeNo, :scanType, 'PROCESSING', :visitId, :taskId, :stationId, :centerId, :intakeId, now())
                """)
                .param("scanId", scanId)
                .param("driverId", driverId)
                .param("sessionId", sessionId)
                .param("bikeNo", bikeNo)
                .param("scanType", scanType)
                .param("visitId", visitId, Types.VARCHAR)
                .param("taskId", taskId, Types.VARCHAR)
                .param("stationId", stationId, Types.VARCHAR)
                .param("centerId", centerId, Types.VARCHAR)
                .param("intakeId", intakeId, Types.VARCHAR)
                .update();
    }
}
