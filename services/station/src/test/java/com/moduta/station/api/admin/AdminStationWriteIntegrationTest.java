package com.moduta.station.api.admin;

import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.TENANT_GENERAL;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.station.application.copy.ApplyTenantName;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.copy.ReconcileTenantSnapshot;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.infra.event.consume.TenantChangeHandler;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경, F-STN-03 관리자 대여소 신규 등록. */
@IntegrationTest
@SpringBootTest(properties = "moduta.station.import-start-delay=PT1H")
@AutoConfigureMockMvc
class AdminStationWriteIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class SaveTime {
        @Bean
        @Primary
        Clock stationSaveClock() {
            return Clock.fixed(Instant.parse("2026-12-19T11:29:59.500+09:00"), ZoneOffset.ofHours(9));
        }
    }

    private static final String BASE = "/admin/station/stations";
    private static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    private static final String KEY = "0193d4e7-1da0-7fa4-a501-f4c7b1632005";
    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String REGISTRATION = """
            {
              "stationName":"가람역", "address":"가람로 12", "latitude":37.5665, "longitude":126.978,
              "districtCode":"11110", "adminDongCode":"1111051500", "rackCount":12,
              "operatingHours":"06:00~23:00", "closedDays":null
            }
            """;
    private static final String EMERGENCY = """
            {"expectedStationVersion":1,"reason":"침수로 인한 출입 금지","status":"PAUSED","emergencyPause":true}
            """;

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ApplyTenantSnapshot snapshots;

    @Autowired
    AutowireCapableBeanFactory beans;

    @Autowired
    DeploymentNames names;

    @Autowired
    ApplyTenantName name;

    @Autowired
    TransactionTemplate transaction;

    @MockitoBean
    TenantQuery tenant;

    @BeforeEach
    void setUp() {
        insertArea();
    }

    private void insertArea() {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
    }

    @Test
    @DisplayName("F-STN-03 E2 API-STN-07 대상 지역이 배포 지역과 다르면 기존 STN_FORBIDDEN으로 거절한다")
    void rejectsRegistrationSentToWrongRegion() throws Exception {
        mvc.perform(post(BASE)
                        .with(TrustedRequests.fromGateway().tenant(DAEJEON).user(TENANT_MASTER, ADMIN))
                        .header("Idempotency-Key", KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(REGISTRATION))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        verifyNoInteractions(tenant);
        assertThat(jdbc.sql("SELECT count(*) FROM station").query(Integer.class).single())
                .isZero();
    }

    @Test
    @DisplayName("F-STN-02·03 신규 지점은 목록과 상세 모두 설치 대기·초기 0대로 조회한다")
    void readsNewStationFromBothEndpoints() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        String id = registeredId();
        mvc.perform(get(BASE).param("status", "WAIT_INSTALL").with(admin(TENANT_GENERAL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].stationId").value(id))
                .andExpect(jsonPath("$.data[0].latitude").isNumber())
                .andExpect(jsonPath("$.data[0].latitude").value(37.5665))
                .andExpect(jsonPath("$.data[0].longitude").isNumber())
                .andExpect(jsonPath("$.data[0].longitude").value(126.978))
                .andExpect(jsonPath("$.data[0].inventory.status").value("INITIAL"))
                .andExpect(jsonPath("$.data[0].inventory.availableCount").value(0))
                .andExpect(jsonPath("$.page.size").value(20));
        mvc.perform(get(BASE + "/{id}", id).with(admin(TENANT_MASTER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationName").value("가람역"))
                .andExpect(jsonPath("$.data.stationVersion").value(1))
                .andExpect(jsonPath("$.data.status").value("WAIT_INSTALL"))
                .andExpect(jsonPath("$.data.inventory.availableCount").value(0));
        mvc.perform(get(BASE).param("size", "").with(admin(TENANT_GENERAL))).andExpect(status().isBadRequest());
        mvc.perform(get(BASE).with(TrustedRequests.fromGateway().tenant(SEOUL).user(UserRole.CITIZEN, ADMIN)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-02 설치 전에는 정보를 수정하거나 운영을 시작할 수 없고 폐쇄 뒤에는 재개할 수 없다")
    void rejectsInvalidTransitions() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("READY", 2));
        String id = registeredId();
        for (String value : java.util.List.of("\"stationName\":\"수정\"", "\"status\":\"OPERATING\"")) {
            change(id, TENANT_GENERAL, "{\"expectedStationVersion\":1,\"reason\":\"작업\"," + value + "}")
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.code").value("STN_CHANGE_NOT_ALLOWED"));
        }
        change(id, TENANT_MASTER, """
            {"expectedStationVersion":1,"reason":"설치 취소","status":"CLOSED"}
            """).andExpect(status().isOk());
        change(id, TENANT_MASTER, """
            {"expectedStationVersion":2,"reason":"재개","status":"OPERATING"}
            """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_CHANGE_NOT_ALLOWED"));
        assertThat(jdbc.sql("SELECT count(*) FROM station_change")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-STN-03 기본 등록 시 설치 대기 지점·최초 이력·재고 0대·변경 이벤트를 한 번만 저장한다")
    void registersStationOnce() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        String id = registeredId();
        register(REGISTRATION)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.stationId").value(id));

        assertThat(jdbc.sql("""
                SELECT s.station_id FROM station s
                JOIN station_inventory i USING (station_id)
                JOIN station_change c USING (station_id, station_version)
                WHERE s.status = 'WAIT_INSTALL' AND s.station_version = 1
                  AND i.available_count = 0 AND i.stock_revision IS NULL
                  AND c.actor_ref = :actor AND c.registration_key = :key
                """)
                        .param("actor", ADMIN)
                        .param("key", KEY)
                        .query(String.class)
                        .single())
                .isEqualTo(id);
        assertSingleChange(id, 1, "WAIT_INSTALL");
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-03 E1 공통 키 만료 후 폐쇄된 지점을 다시 등록해도 최초 201을 돌려주고 다른 내용은 거절한다")
    void replaysRegistrationAfterExpiryAndClosure() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("PAUSED", 4));
        String id = registeredId();
        change(id, TENANT_MASTER, """
                {"expectedStationVersion":1,"status":"CLOSED","reason":"설치 계획 취소"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));

        // 공통 24시간 보관 기간이 지난 뒤에는 최초 등록 이력만으로 요청을 구분해야 한다.
        assertThat(jdbc.sql("DELETE FROM idempotency_key WHERE idempotency_key = :key")
                        .param("key", KEY)
                        .update())
                .isOne();
        register(REGISTRATION.replace("가람역", "가람역 북문"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_KEY_CONFLICT"));
        assertThat(registeredId()).isEqualTo(id);
        assertThat(jdbc.sql("SELECT status FROM station").query(String.class).single())
                .isEqualTo("CLOSED");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station_change")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-03 E2 종료 예정 시각이 지나 자산 등록이 차단되면 현재 상태가 활성이어도 등록하지 않는다")
    void rejectsExpiredRegistrationWindow() throws Exception {
        when(tenant.status(null)).thenReturn(endingTenant(false));
        register(REGISTRATION)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_REGISTRATION_BLOCKED"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station").query(Integer.class).single())
                .isZero();
        assertNoChanges();
    }

    private ObjectNode endingTenant(boolean allowed) {
        var blocked = (ObjectNode) tenantStatus("ACTIVE", 3);
        blocked.put("latestChangeNo", 4);
        ((ObjectNode) blocked.path("flags")).put("isAssetRegistrationAllowed", allowed);
        blocked.set("reservation", json.readTree("""
                {
                  "reservationNo":4,"targetStatus":"ENDED","effectiveAt":"2026-12-19T11:30:00+09:00",
                  "flags":{"isSelectable":false,"isMapVisible":false,"isPurchaseAllowed":false,
                           "isRentalAllowed":false,"isPolicySaveAllowed":false,"isAccountManageAllowed":false,
                           "isAssetRegistrationAllowed":false}
                }
                """));
        return blocked;
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-19T11:30:00+09:00", "2026-12-19T11:31:00+09:00", ""})
    @DisplayName("F-STN-03 E3 종료 예정과 등록 허용이 모순되거나 확인 시각이 없으면 저장하지 않는다")
    void rejectsInconsistentPermission(String checkedAt) throws Exception {
        ObjectNode source = endingTenant(true);
        if (checkedAt.isEmpty()) source.remove("checkedAt");
        else source.put("checkedAt", checkedAt);
        when(tenant.status(null)).thenReturn(source);
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertThat(jdbc.sql("SELECT count(*) FROM tenant_snapshot")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 원본 확인 후 잠금 획득 시 종료 시각에 도달하면 등록을 차단한다")
    void refusesApprovalExpiredWhileWaitingForLock() throws Exception {
        var source = endingTenant(true).put("checkedAt", "2026-12-19T11:29:59+09:00");
        ((ObjectNode) source.path("reservation")).put("effectiveAt", "2026-12-19T11:29:59.500+09:00");
        when(tenant.status(null)).thenReturn(source);
        register(REGISTRATION)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_REGISTRATION_BLOCKED"));
        assertNoRegistration();
    }

    @Test
    @DisplayName("F-STN-03 종료 예정 시각 직전까지는 원본의 등록 허용을 따른다")
    void acceptsBeforeScheduledEnd() throws Exception {
        var source = endingTenant(true).put("checkedAt", "2026-12-19T11:29:59+09:00");
        when(tenant.status(null)).thenReturn(source);
        assertSingleChange(registeredId(), 1, "WAIT_INSTALL");
    }

    @Test
    @DisplayName("F-STN-03·12 같은 종료 예약의 시각 표현과 저장 정밀도만 다르면 정상 등록한다")
    void acceptsSameReservationAfterSnapshotRoundTrip() throws Exception {
        var scheduled = endingTenant(true).put("checkedAt", "2026-12-19T11:29:59+09:00");
        var reservation = (ObjectNode) scheduled.path("reservation");
        reservation.put("effectiveAt", "2026-12-19T11:30:00.123456789+09:00");
        snapshots.execute(() -> scheduled);
        reservation.put("effectiveAt", "2026-12-19T02:30:00.123456789Z");
        when(tenant.status(null)).thenReturn(scheduled);
        assertSingleChange(registeredId(), 1, "WAIT_INSTALL");
    }

    @Test
    @DisplayName("F-STN-03·12 모순된 종료 응답이 기존 지자체 사본에 영구 차단을 남기지 않는다")
    void rejectsContradictoryEndBeforeUpdatingSnapshot() throws Exception {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var ended = (ObjectNode) tenantStatus("ENDED", 4);
        ended.put("endedAt", "2026-12-19T11:00:04+09:00");
        when(tenant.status(null)).thenReturn(ended);
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertThat(jdbc.sql(
                                "SELECT current_status='ACTIVE' AND applied_no=3 AND blocked_at IS NULL FROM tenant_snapshot")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E2 종료 확정 뒤 늦게 도착한 활성 응답은 등록을 다시 열지 않는다")
    void keepsClosedEvenWithOlderApproval() throws Exception {
        var ended = (ObjectNode) tenantStatus("ENDED", 6);
        ended.put("endedAt", "2026-12-19T11:00:04+09:00");
        ((ObjectNode) ended.path("flags")).put("isAssetRegistrationAllowed", false);
        snapshots.execute(() -> ended);
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 5));
        register(REGISTRATION)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_REGISTRATION_BLOCKED"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E3 같은 적용 번호의 실제 상태가 다르면 자료를 저장하지 않는다")
    void refusesInconsistentStatus() throws Exception {
        snapshots.execute(() -> tenantStatus("PAUSED", 4));
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 4));
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E1·E4 행정구역 기준표 미적재로 503을 반환한 뒤 같은 키로 최초 본문만 재시도한다")
    void retriesAfterMissingAreaData() throws Exception {
        jdbc.sql("DELETE FROM admin_area WHERE district_code='11110'").update();
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_AREA_UNAVAILABLE"));
        assertNoRegistration();

        insertArea();
        register(REGISTRATION.replace("가람로 12", "가람로 15"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_KEY_CONFLICT"));
        verifyNoInteractions(tenant);
        assertNoRegistration();

        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        String id = registeredId();
        assertThat(registeredId()).isEqualTo(id);
        verify(tenant).status(null);
        assertSingleChange(id, 1, "WAIT_INSTALL");
    }

    @Test
    @DisplayName("F-STN-03 E1·E3 지자체 조회 실패 후 같은 키로 본문을 바꾸면 거절하고 최초 본문만 재시도한다")
    void retriesAfterTenantFailure() throws Exception {
        when(tenant.status(null))
                .thenAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    throw new BusinessException(StationErrorCode.STN_TENANT_UNAVAILABLE);
                })
                .thenReturn(tenantStatus("ACTIVE", 3));
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertNoRegistration();
        register(REGISTRATION.replace("가람로 12", "가람로 15"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_KEY_CONFLICT"));
        verify(tenant).status(null);
        assertNoRegistration();
        String id = registeredId();
        assertThat(registeredId()).isEqualTo(id);
        verify(tenant, times(2)).status(null);
        assertSingleChange(id, 1, "WAIT_INSTALL");
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "reservationNo", "targetStatus", "effectiveAt", "flags"})
    @DisplayName("F-STN-03·12 같은 최신 변경 번호의 종료 예정이 다르면 사본을 유지하고 등록을 보류한다")
    void refusesConflictingReservation(String field) throws Exception {
        var scheduled = endingTenant(true).put("checkedAt", "2026-12-19T11:29:59+09:00");
        snapshots.execute(() -> scheduled);
        var before = jdbc.sql("SELECT to_jsonb(t)::text FROM tenant_snapshot t")
                .query(String.class)
                .single();
        var source = scheduled.deepCopy();
        var reservation = (ObjectNode) source.path("reservation");
        switch (field) {
            case "missing" -> source.putNull("reservation");
            case "reservationNo" -> reservation.put("reservationNo", 3);
            case "targetStatus" -> reservation.put("targetStatus", "PAUSED");
            case "effectiveAt" -> reservation.put("effectiveAt", "2026-12-19T11:31:00+09:00");
            case "flags" -> ((ObjectNode) reservation.path("flags")).put("isMapVisible", true);
            default -> throw new AssertionError(field);
        }
        var cancelled = scheduled.deepCopy().put("latestChangeNo", 5).putNull("reservation");
        when(tenant.status(null)).thenReturn(source).thenReturn(cancelled);

        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertNoRegistration();
        assertThat(jdbc.sql("SELECT to_jsonb(t)::text FROM tenant_snapshot t")
                        .query(String.class)
                        .single())
                .isEqualTo(before);
        assertSingleChange(registeredId(), 1, "WAIT_INSTALL");
    }

    @Test
    @DisplayName("F-STN-03 E4 행정동과 자치구가 맞지 않으면 등록하지 않는다")
    void rejectsUnknownArea() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        register(REGISTRATION.replace("1111051500", "1111053000"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_AREA"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02 기본 정보 변경은 생략한 값과 재고를 유지하고 null로 지정한 운영시간만 지운다")
    void changesOnlySubmittedFields() throws Exception {
        operatingStation();
        change(STATION, TENANT_GENERAL, """
                {"expectedStationVersion":1,"stationName":"가람역 북문","operatingHours":null,"reason":"안내판 정정"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationVersion").value(2))
                .andExpect(jsonPath("$.data.stationName").value("가람역 북문"))
                .andExpect(jsonPath("$.data.operatingHours").hasJsonPath())
                .andExpect(jsonPath("$.data.operatingHours").doesNotExist())
                .andExpect(jsonPath("$.data.closedDays").value("일요일"))
                .andExpect(jsonPath("$.data.inventory.availableCount").value(4));
        assertSingleChange(STATION, 2, "OPERATING");
        assertThat(jdbc.sql("SELECT reason FROM station_change")
                        .query(String.class)
                        .single())
                .isEqualTo("안내판 정정");
        verifyNoInteractions(tenant);
    }

    @ParameterizedTest
    @ValueSource(strings = {"INVALID_END", "CONFLICT", "MISSED_APPLY"})
    @DisplayName("F-STN-02·12 E1·E2 잘못된 종료·상태 충돌·적용 누락 후 모든 인스턴스가 원본 대조 전까지 변경을 보류한다")
    void holdsAcrossInstances(String reason) throws Exception {
        operatingStation();
        var other = beans.createBean(ApplyTenantSnapshot.class);
        other.execute(() -> tenantStatus("ACTIVE", 3));
        assertThat(other).isNotSameAs(snapshots);
        assertThat(other.hasReconciledStatus()).isTrue();
        assertThat(snapshots.hasReconciledStatus()).isTrue();
        var events =
                new TenantChangeHandler(json, names, other, name, new ReconcileTenantSnapshot(tenant, other, name));
        var payload = switch (reason) {
            case "INVALID_END" ->
                ((ObjectNode) tenantStatus("ENDED", 4))
                        .put("changeType", "APPLY")
                        .put("changeNo", 4)
                        .put("previousAppliedNo", 3);
            case "CONFLICT" ->
                ((ObjectNode) tenantStatus("PAUSED", 3))
                        .put("changeType", "APPLY")
                        .put("changeNo", 3)
                        .put("previousAppliedNo", 2);
            default ->
                ((ObjectNode) tenantStatus("ACTIVE", 5))
                        .put("changeType", "APPLY")
                        .put("changeNo", 5)
                        .put("previousAppliedNo", 4);
        };
        String event = """
                {"tenantId":"001","eventType":"EV-TNT-02","schemaVersion":1,"payload":%s}
                """.formatted(payload);
        var restored = tenantStatus("ACTIVE", "MISSED_APPLY".equals(reason) ? 5 : 3);
        when(tenant.status(null))
                .thenAnswer(call -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                            .isFalse();
                    assertThat(snapshots.hasReconciledStatus()).isFalse();
                    throw new BusinessException(StationErrorCode.STN_TENANT_UNAVAILABLE);
                })
                .thenThrow(new BusinessException(StationErrorCode.STN_TENANT_UNAVAILABLE))
                .thenReturn(tenantStatus("ACTIVE", 2), restored);
        if ("INVALID_END".equals(reason)) {
            assertThatThrownBy(() -> events.onStatus(event)).isInstanceOf(MessageConversionException.class);
        } else {
            events.onStatus(event);
        }
        assertThat(other.hasReconciledStatus()).isFalse();
        String correction = """
                {"expectedStationVersion":1,"rackCount":15,"reason":"거치대 확인"}
                """;
        change(STATION, TENANT_GENERAL, correction)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        change(STATION, TENANT_MASTER, """
                {"expectedStationVersion":1,"status":"CLOSED","reason":"폐쇄 요청"}
                """)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertOperatingUnchanged();
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        change(STATION, TENANT_GENERAL, correction).andExpect(status().isOk());
        assertThat(other.hasReconciledStatus()).isTrue();
        assertSingleChange(STATION, 2, "OPERATING");
        verify(tenant, times(4)).status(null);
    }

    @Test
    @DisplayName("F-STN-12 E2 대조 롤백과 새 보류 이전에 시작한 조회는 다른 인스턴스의 보류를 해제하지 못한다")
    void rejectsOutdatedReconciliation() {
        operatingStation();
        var other = beans.createBean(ApplyTenantSnapshot.class);
        other.requireReconciliation();
        transaction.executeWithoutResult(tx -> {
            snapshots.execute(() -> tenantStatus("ACTIVE", 3));
            tx.setRollbackOnly();
        });
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        snapshots.execute(() -> {
            other.requireReconciliation();
            return tenantStatus("ACTIVE", 3);
        });
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        other.execute(() -> tenantStatus("ACTIVE", 3));
        assertThat(snapshots.hasReconciledStatus()).isTrue();
    }

    @Test
    @DisplayName("F-STN-02 기본 같은 정보를 저장하면 버전을 올리거나 이력과 이벤트를 만들지 않는다")
    void skipsNoOp() throws Exception {
        operatingStation();
        change(STATION, TENANT_MASTER, """
                {"expectedStationVersion":1,"rackCount":12,"reason":"거치대 확인"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationVersion").value(1));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02 E2 상세를 읽은 뒤 다른 관리자가 변경했다면 이전 버전으로 덮어쓸 수 없다")
    void rejectsStaleVersion() throws Exception {
        operatingStation();
        change(STATION, TENANT_MASTER, """
                {"expectedStationVersion":1,"rackCount":15,"reason":"거치대 증설"}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationVersion").value(2));
        change(STATION, TENANT_GENERAL, """
                {"expectedStationVersion":1,"rackCount":7,"reason":"거치대 정정"}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_VERSION_CONFLICT"));
        assertThat(jdbc.sql("SELECT rack_count FROM station")
                        .query(Integer.class)
                        .single())
                .isEqualTo(15);
        assertSingleChange(STATION, 2, "OPERATING");
    }

    @ParameterizedTest
    @ValueSource(strings = {"PAUSED", "CLOSED"})
    @DisplayName("F-STN-02 E4 한 지점에 비콘이 여러 개여도 마지막 반납처의 일반 중지와 폐쇄는 거절한다")
    void protectsLastReturnStation(String target) throws Exception {
        operatingStation();
        change(STATION, TENANT_MASTER, """
                {"expectedStationVersion":1,"status":"%s","reason":"출입로 공사"}
                """.formatted(target))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_LAST_RETURN_STATION"));
        assertNoChanges();
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 6})
    @DisplayName("F-STN-02 E4 관할 MASTER는 운영 중지 적용 번호가 일치할 때 마지막 반납처를 긴급 중지할 수 있다")
    void pausesLastReturnStationInEmergency(int latest) throws Exception {
        operatingStation();
        var paused = (ObjectNode) tenantStatus("PAUSED", 4);
        paused.put("latestChangeNo", latest);
        snapshots.execute(() -> paused);
        when(tenant.status(null)).thenReturn(paused);
        change(STATION, TENANT_MASTER, EMERGENCY)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.stationVersion").value(2));
        assertSingleChange(STATION, 2, "PAUSED");
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-02 E4 이전 운영 중지 적용 번호로는 현재의 마지막 반납처를 긴급 중지할 수 없다")
    void rejectsOutdatedEmergencyApproval() throws Exception {
        operatingStation();
        snapshots.execute(() -> tenantStatus("PAUSED", 6));
        when(tenant.status(null)).thenReturn(tenantStatus("PAUSED", 4));
        change(STATION, TENANT_MASTER, EMERGENCY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_EMERGENCY_NOT_ALLOWED"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02·12 재개 적용 5번보다 예약 6번이 먼저 오면 이전 중지 승인으로 마지막 반납처를 닫지 않는다")
    void rejectsEmergencyDuringMissedResume() throws Exception {
        operatingStation();
        JsonNode paused = tenantStatus("PAUSED", 4);
        snapshots.execute(() -> paused);
        var next = (ObjectNode) tenantStatus("ACTIVE", 5);
        next.put("changeType", "SCHEDULE").put("changeNo", 6);
        var reservation = (ObjectNode) endingTenant(false).path("reservation");
        next.set("reservation", reservation.put("reservationNo", 6).put("effectiveAt", "2026-12-20T11:30:00+09:00"));
        when(tenant.status(null)).thenAnswer(call -> {
            assertThat(snapshots.execute(next).needsReconciliation()).isTrue();
            return paused;
        });

        change(STATION, TENANT_MASTER, EMERGENCY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_EMERGENCY_NOT_ALLOWED"));
        assertThat(jdbc.sql("""
                SELECT current_status='PAUSED' AND applied_no=4 AND latest_change_no=6 AND reservation_no=6
                FROM tenant_snapshot
                """).query(Boolean.class).single()).isTrue();
        assertOperatingUnchanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"stationName\":\"동문\"", "\"status\":\"CLOSED\""})
    @DisplayName("F-STN-02·12 사본이 없고 원본 조회가 실패하면 정보 변경과 폐쇄 모두 보류한다")
    void blocksChangeWhenSnapshotCannotBeRestored(String field) throws Exception {
        operatingStation();
        jdbc.sql("DELETE FROM tenant_snapshot").update();
        when(tenant.status(null)).thenThrow(new BusinessException(StationErrorCode.STN_TENANT_UNAVAILABLE));
        change(STATION, TENANT_MASTER, """
                {"expectedStationVersion":1,"reason":"현장 공사",%s}
                """.formatted(field))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        verify(tenant).status(null);
        assertOperatingUnchanged();
    }

    @Test
    @DisplayName("F-STN-02·12 이름만 있는 사본은 잠금 전에 현재 상태를 복구하고 이후 일반 변경은 사본을 사용한다")
    void restoresMissingStatusBeforeChange() throws Exception {
        operatingStation();
        jdbc.sql("DELETE FROM tenant_snapshot").update();
        jdbc.sql("INSERT INTO tenant_snapshot(singleton_key, region_name, info_change_no) VALUES (1,'가람시',1)")
                .update();
        when(tenant.status(null)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return tenantStatus("ACTIVE", 5);
        });
        change(STATION, TENANT_GENERAL, """
                {"expectedStationVersion":1,"reason":"거치대 추가","rackCount":15}
                """).andExpect(status().isOk());
        change(STATION, TENANT_GENERAL, """
                {"expectedStationVersion":2,"reason":"거치대 확인","rackCount":15}
                """).andExpect(status().isOk());
        verify(tenant).status(null);
        assertThat(jdbc.sql(
                                "SELECT region_name='가람시' AND current_status='ACTIVE' AND applied_no=5 FROM tenant_snapshot")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        assertSingleChange(STATION, 2, "OPERATING");
    }

    @Test
    @DisplayName("F-STN-02·12 사본을 복구하며 지자체 종료가 확인되면 기존 대여소를 수정할 수 없다")
    void rejectsChangeAfterRestoringEndedStatus() throws Exception {
        operatingStation();
        jdbc.sql("DELETE FROM tenant_snapshot").update();
        var ended = (ObjectNode) tenantStatus("ENDED", 6);
        ended.put("endedAt", "2026-12-19T11:00:04+09:00");
        ((ObjectNode) ended.path("flags")).put("isAssetRegistrationAllowed", false);
        when(tenant.status(null)).thenReturn(ended);
        change(STATION, TENANT_GENERAL, """
                {"expectedStationVersion":1,"reason":"안내판 정정","stationName":"동문"}
                """)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_CHANGE_NOT_ALLOWED"));
        assertOperatingUnchanged();
    }

    @Test
    @DisplayName("F-STN-02 E4 관할 GENERAL에게는 마지막 반납처 긴급 중지 권한이 없다")
    void forbidsGeneralEmergency() throws Exception {
        operatingStation();
        snapshots.execute(() -> tenantStatus("PAUSED", 4));
        change(STATION, TENANT_GENERAL, EMERGENCY)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02 E4 두 지점을 동시에 닫아도 반납할 수 있는 지점은 하나 남는다")
    void serializesClosures() throws Exception {
        operatingStation();
        String second = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
        jdbc.sql("""
                INSERT INTO station (station_id,station_name,address,latitude,longitude,district_code,
                  admin_dong_code,rack_count,status)
                SELECT :id,'두 번째 반납처',address,latitude,longitude,district_code,admin_dong_code,rack_count,status
                  FROM station WHERE station_id=:first
                """).param("id", second).param("first", STATION).update();
        jdbc.sql("INSERT INTO beacon(beacon_id,station_id,installed_at) VALUES ('001-B019',:id,now())")
                .param("id", second)
                .update();
        CyclicBarrier start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> closeAtBarrier(STATION, start));
            var other = pool.submit(() -> closeAtBarrier(second, start));
            assertThat(new Integer[] {first.get(20, TimeUnit.SECONDS), other.get(20, TimeUnit.SECONDS)})
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(jdbc.sql("SELECT count(*) FROM station WHERE status='OPERATING'")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isOne();
    }

    private int closeAtBarrier(String id, CyclicBarrier start) throws Exception {
        start.await(10, TimeUnit.SECONDS);
        return change(id, TENANT_MASTER, """
                {"expectedStationVersion":1,"status":"CLOSED","reason":"현장 공사"}
                """).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("F-STN-03 E1 동시 등록도 같은 최초 결과로 끝나고 지점과 이력, 이벤트는 각 한 건이다")
    void serializesRegistration() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("READY", 3));
        CyclicBarrier start = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return registeredId();
            });
            var other = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return registeredId();
            });
            String id = first.get(20, TimeUnit.SECONDS);
            assertThat(other.get(20, TimeUnit.SECONDS)).isEqualTo(id);
            assertSingleChange(id, 1, "WAIT_INSTALL");
        }
        assertThat(jdbc.sql("SELECT count(*) FROM station").query(Integer.class).single())
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "\"address\":\"다른 주소\"",
                "\"status\":\"PAUSED\",\"rackCount\":2",
                "\"operatingHours\":null,\"availableCount\":4",
                "\"stationName\":null",
                "\"stationName\":123",
                "\"stationName\":1.5",
                "\"operatingHours\":false",
                "\"rackCount\":0",
                "\"rackCount\":1.5",
                "\"rackCount\":\"5\"",
                "\"confirmedSameSite\":true,\"stationName\":\"남문\"",
                "\"status\":\"CLOSED\",\"emergencyPause\":true"
            })
    @DisplayName("F-STN-02 E2 현장 확인 누락·상태와 정보 혼합·잘못된 필드·재고 직접 수정은 거절한다")
    void rejectsInvalidChanges(String fragment) throws Exception {
        operatingStation();
        change(STATION, TENANT_MASTER, "{\"expectedStationVersion\":1,\"reason\":\"정정\"," + fragment + "}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02 같은 위치의 좌표만 정정할 때 두 코드를 확인하고 근거와 기존 비콘을 보존한다")
    void correctsLocation() throws Exception {
        operatingStation();
        change(STATION, TENANT_GENERAL, """
            {"expectedStationVersion":1,"reason":"현장 재측정","latitude":37.12345678,
             "confirmedSameSite":true,"districtCode":"11110","adminDongCode":"1111051500"}
            """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.latitude").value(37.1234568));
        assertThat(jdbc.sql("""
            SELECT count(*) FROM station_change c JOIN outbox_event o ON o.message_key=c.station_id
              WHERE c.changed_fields->>'confirmedSameSite'='true' AND c.changed_at=o.occurred_at
                AND (o.payload->>'changedAt')::timestamptz=c.changed_at
                AND o.payload->'beaconIds'='["001-B017","001-B018"]'::jsonb
            """).query(Integer.class).single()).isOne();
    }

    private String registeredId() throws Exception {
        byte[] body = register(REGISTRATION)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("WAIT_INSTALL"))
                .andExpect(jsonPath("$.data.stationVersion").value(1))
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        return json.readTree(body).path("data").path("stationId").asString();
    }

    private ResultActions register(String body) throws Exception {
        return mvc.perform(post(BASE)
                .with(admin(TENANT_MASTER).idempotencyKey(KEY))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions change(String id, UserRole role, String body) throws Exception {
        return mvc.perform(patch(BASE + "/{stationId}", id)
                .with(admin(role))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private TrustedRequests admin(UserRole role) {
        return TrustedRequests.fromGateway().tenant(SEOUL).user(role, ADMIN).userTenant(SEOUL);
    }

    private JsonNode tenantStatus(String status, int appliedNo) {
        boolean active = status.equals("ACTIVE");
        return json.readTree("""
                {
                  "tenantId":"001", "operationStatus":"%s", "appliedNo":%d, "latestChangeNo":%d,
                  "appliedAt":"2026-12-19T11:00:04+09:00", "firstActivatedAt":"2026-12-18T09:00:00+09:00",
                  "reservation":null, "reservationResult":null, "endedAt":null, "terminationType":null,
                  "cleanupCompletedAt":null, "checkedAt":"2026-12-19T12:00:00+09:00",
                  "flags":{"isSelectable":%b,"isMapVisible":true,"isPurchaseAllowed":%b,
                           "isRentalAllowed":%b,"isPolicySaveAllowed":true,"isAccountManageAllowed":true,
                           "isAssetRegistrationAllowed":true}
                }
                """.formatted(status, appliedNo, appliedNo, active, active, active));
    }

    private void operatingStation() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude, district_code,
                                     admin_dong_code, rack_count, status, operating_hours, closed_days)
                VALUES (:id, '가람역', '가람로 12', 37.5665, 126.978, '11110', '1111051500',
                        12, 'OPERATING', '06:00~23:00', '일요일')
                """).param("id", STATION).update();
        jdbc.sql("""
                INSERT INTO station_inventory (station_id, available_count, stock_revision, stock_changed_at, applied_at)
                VALUES (:id, 4, 1, now(), now())
                """).param("id", STATION).update();
        jdbc.sql("""
                INSERT INTO beacon (beacon_id, station_id, installed_at)
                VALUES ('001-B017', :id, now()), ('001-B018', :id, now())
                """).param("id", STATION).update();
    }

    private void assertSingleChange(String id, int version, String state) {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station_change")
                        .query(Integer.class)
                        .single())
                .isOne();
        assertThat(jdbc.sql("""
                SELECT s.status FROM station s JOIN station_change c USING (station_id, station_version)
                WHERE s.station_id = :id AND s.station_version = :version AND c.status = s.status
                """)
                        .param("id", id)
                        .param("version", version)
                        .query(String.class)
                        .single())
                .isEqualTo(state);
        assertThat(jdbc.sql("""
                SELECT payload ->> 'status' FROM outbox_event
                WHERE event_type = 'EV-STN-01' AND topic = '001.station.station-changed'
                  AND message_key = :id AND payload ->> 'stationId' = :id
                  AND (payload ->> 'stationVersion')::bigint = :version
                """)
                        .param("id", id)
                        .param("version", version)
                        .query(String.class)
                        .single())
                .isEqualTo(state);
    }

    private void assertOperatingUnchanged() {
        assertThat(jdbc.sql("""
                SELECT status='OPERATING' AND station_version=1 AND station_name='가람역'
                FROM station WHERE station_id=:id
                """).param("id", STATION).query(Boolean.class).single())
                .isTrue();
        assertNoChanges();
    }

    private void assertNoRegistration() {
        assertThat(jdbc.sql("SELECT count(*) FROM station").query(Integer.class).single())
                .isZero();
        assertThat(jdbc.sql("SELECT count(*) FROM station_inventory")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertNoChanges();
    }

    private void assertNoChanges() {
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station_change")
                        .query(Integer.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Autowired
    com.moduta.station.application.station.ReceiveStationImport receive;

    @Autowired
    com.moduta.station.application.station.ProcessStationImports process;

    @Autowired
    com.moduta.station.application.station.ReadStationImport results;

    private ObjectNode batch(int n, int total, String stage) {
        return json.createObjectNode()
                .put("stage", stage)
                .put("submissionId", ADMIN)
                .put("batchNo", n)
                .put("batchCount", total);
    }

    private ObjectNode site(int line, String name, double latitude) {
        return ((ObjectNode) json.readTree(REGISTRATION))
                .put("stationName", name)
                .put("latitude", latitude)
                .put("sourceKey", "00" + line)
                .put("rowNo", line);
    }

    @Test
    @DisplayName("묶음 누락 대기 후 같은 이름과 좌표가 모두 일치한 경우만 거절하고 성공 번호를 보존한다")
    void bulk() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        when(tenant.status(null)).thenThrow(new IllegalStateException("offline"));
        var first = batch(1, 2, "STATION");
        first.putArray("rows").add(site(2, "중앙", 37.5)).add(site(3, "중앙", 37.6));
        receive.execute(KEY, KEY + ":STATION:batch:1", first, false);
        assertThat(results.execute(KEY, "STATION", null).data().missingBatchNos())
                .containsExactly(2);
        var second = batch(2, 2, "STATION");
        second.putArray("rows").add(site(4, "서쪽", 37.5)).add(site(5, "중앙", 37.5));
        receive.execute(KEY, KEY + ":STATION:batch:2", second, false);
        process.execute(KEY);
        var data = results.execute(KEY, "STATION", null).data();
        assertThat(data.status()).isEqualTo("COMPLETED");
        assertThat(data.completedCount()).isEqualTo(4);
        assertThat(jdbc.sql("select count(*) from outbox_event where topic='001.station.station-changed-bulk'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        assertThat(data.rows().getLast().failureReason()).isEqualTo("STN_STATION_DUPLICATE");
        assertThat(jdbc.sql("select count(*) from station_inventory")
                        .query(Integer.class)
                        .single())
                .isEqualTo(3);
        receive.execute(KEY, KEY + ":STATION:batch:1", first, false);
        assertThat(results.execute(KEY, "STATION", null).data()).isEqualTo(data);
        var resume = json.createObjectNode().put("stage", "STATION").put("resumeSeq", 1);
        resume.putArray("sourceKeys").add("002").add("005");
        assertThatThrownBy(() -> receive.execute(KEY, KEY + ":STATION:resume:1", resume, true))
                .isInstanceOf(BusinessException.class);
        resume.putArray("sourceKeys").add("005");
        receive.execute(KEY, KEY + ":STATION:resume:2", resume.put("resumeSeq", 2), true);
        process.execute(KEY);
        var retried = results.execute(KEY, "STATION", null).data();
        assertThat(retried.rows().getFirst()).isEqualTo(data.rows().getFirst());
        assertThat(retried.rows().getLast().resumeSeq()).isEqualTo(2);
    }

    @Test
    @DisplayName("비콘 등록은 지역별로 판단하고 묶음 내용 변경을 차단한다")
    void bulkBeacons() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var input = batch(1, 1, "BEACON");
        var rows = input.putArray("rows");
        rows.addObject().put("sourceKey", "001-A").put("rowNo", 2);
        rows.addObject().put("sourceKey", "002-B").put("rowNo", 3);
        receive.execute(KEY, KEY + ":BEACON:batch:1", input, false);
        process.execute(KEY);
        var data = results.execute(KEY, "BEACON", null).data();
        assertThat(data.rows().getFirst().beaconStatus()).isEqualTo("UNINSTALLED");
        assertThat(data.rows().getLast().failureReason()).isEqualTo("STN_BEACON_REGION_MISMATCH");
        rows.addObject().put("sourceKey", "001-C").put("rowNo", 4);
        assertThatThrownBy(() -> receive.execute(KEY, KEY + ":BEACON:batch:1", input, false))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("설치와 철거가 다른 묶음이어도 마지막 비콘 교체를 한 번에 반영한다")
    void replaceAcrossBatches() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        String siteId = registeredId();
        jdbc.sql("insert into beacon(beacon_id,station_id,installed_at) values('001-OLD',?,now())")
                .param(siteId)
                .update();
        jdbc.sql("insert into beacon(beacon_id) values('001-NEW')").update();
        jdbc.sql("update station set status='OPERATING' where station_id=?")
                .param(siteId)
                .update();
        var first = batch(1, 2, "MAPPING");
        first.putArray("rows")
                .addObject()
                .put("sourceKey", "001-OLD")
                .put("rowNo", 2)
                .put("stationId", siteId)
                .put("action", "REMOVE");
        var second = batch(2, 2, "MAPPING");
        second.putArray("rows")
                .addObject()
                .put("sourceKey", "001-NEW")
                .put("rowNo", 3)
                .put("stationId", siteId)
                .put("action", "INSTALL");
        receive.execute(KEY, KEY + ":MAPPING:batch:1", first, false);
        receive.execute(KEY, KEY + ":MAPPING:batch:2", second, false);
        process.execute(KEY);
        var output = results.execute(KEY, "MAPPING", null).data().rows();
        assertThat(output.getFirst().beaconStatus()).isEqualTo("REMOVED");
        assertThat(output.getLast().beaconStatus()).isEqualTo("INSTALLED");
    }

    @Test
    @DisplayName("F-STN-05 E2 운영 종료 확정 후 미등록 처리")
    void endedImport() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var input = batch(1, 1, "STATION");
        input.putArray("rows").add(site(2, "서쪽", 37.5));
        receive.execute(KEY, KEY + ":STATION:batch:1", input, false);
        var ended = (ObjectNode) tenantStatus("ENDED", 6);
        ended.put("endedAt", "2026-12-19T11:00:04+09:00");
        ((ObjectNode) ended.path("flags")).put("isAssetRegistrationAllowed", false);
        snapshots.execute(() -> ended);
        process.execute(KEY);
        var data = results.execute(KEY, "STATION", null).data();
        assertThat(data.status()).isEqualTo("BLOCKED");
        assertThat(data.stageNotRegistered()).isTrue();
        assertThat(jdbc.sql("select status from import_result")
                        .query(String.class)
                        .single())
                .isEqualTo("NOT_REGISTERED");
    }

    @Test
    @DisplayName("F-STN-12 사본이 없으면 접수하지 않고 대조 전에는 처리하지 않는다")
    void pauseWhenUnverified() {
        var input = batch(1, 1, "STATION");
        input.putArray("rows").add(site(2, "서쪽", 37.5));
        assertThatThrownBy(() -> receive.execute(KEY, KEY + ":STATION:batch:1", input, false))
                .isInstanceOf(com.moduta.common.core.error.BusinessException.class);
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        receive.execute(KEY, KEY + ":STATION:batch:1", input, false);
        snapshots.requireReconciliation();
        process.execute(KEY);
        assertThat(jdbc.sql("select count(*) from station").query(Integer.class).single())
                .isZero();
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        process.execute(KEY);
        assertThat(jdbc.sql("select count(*) from station").query(Integer.class).single())
                .isOne();
    }

    @org.springframework.beans.factory.annotation.Autowired
    com.moduta.station.infra.scheduler.StationImportSchedule importSchedule;

    @org.junit.jupiter.api.Test
    void reconcileEmptyQueue() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        snapshots.requireReconciliation();
        assertThat(snapshots.hasReconciledStatus()).isFalse();
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        importSchedule.execute();
        assertThat(snapshots.hasReconciledStatus()).isTrue();
    }

    @Test
    void incompleteEnd() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var input = batch(1, 2, "STATION");
        input.putArray("rows").add(site(2, "West", 37.5));
        receive.execute(KEY, KEY + ":STATION:batch:1", input, false);
        var ended = (ObjectNode) tenantStatus("ENDED", 6);
        ended.put("endedAt", "2026-12-19T11:00:04+09:00");
        ((ObjectNode) ended.path("flags")).put("isAssetRegistrationAllowed", false);
        snapshots.execute(() -> ended);
        var data = results.execute(KEY, "STATION", null).data();
        assertThat(data.status()).isEqualTo("BLOCKED");
        assertThat(data.missingBatchNos()).containsExactly(2);
    }

    @Test
    void boundedBatch() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var input = batch(1, 5001, "STATION");
        input.putArray("rows").add(site(2, "West", 37.5));
        assertThatThrownBy(() -> receive.execute(KEY, KEY + ":STATION:batch:1", input, false))
                .isInstanceOf(BusinessException.class);
        input.put("batchCount", 5000);
        receive.execute(KEY, KEY + ":STATION:batch:1", input, false);
        assertThat(results.execute(KEY, "STATION", null).data().missingBatchNos())
                .hasSize(4999);
        jdbc.sql("update import_job set batch_count=5001 where job_id=?")
                .param(KEY)
                .update();
        assertThatThrownBy(() -> results.execute(KEY, "STATION", null)).isInstanceOf(BusinessException.class);
    }

    @Test
    void beaconCodePoints() {
        snapshots.execute(() -> tenantStatus("ACTIVE", 3));
        var input = batch(1, 1, "BEACON");
        var row = input.putArray("rows").addObject().put("rowNo", 2);
        String ch = Character.toString(0x20000);
        row.put("sourceKey", "001-" + ch.repeat(37));
        assertThatThrownBy(() -> receive.execute(KEY, KEY + ":BEACON:batch:1", input, false))
                .isInstanceOf(BusinessException.class);
        row.put("sourceKey", "001-" + ch.repeat(36));
        receive.execute(KEY, KEY + ":BEACON:batch:1", input, false);
        process.execute(KEY);
        assertThat(results.execute(KEY, "BEACON", null).data().rows().getFirst().beaconStatus())
                .isEqualTo("UNINSTALLED");
    }
}
