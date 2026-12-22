package com.moduta.station.api.admin;

import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.TENANT_GENERAL;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.station.application.copy.ApplyTenantSnapshot;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.domain.StationErrorCode;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경, F-STN-03 관리자 대여소 신규 등록. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class AdminStationWriteIntegrationTest {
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

    @MockitoBean
    TenantQuery tenant;

    @BeforeEach
    void setUp() {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
    }

    @Test
    @DisplayName("F-STN-02·03 신규 지점은 목록과 상세 모두 설치 대기·초기 0대로 조회한다")
    void readsNewStationFromBothEndpoints() throws Exception {
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 3));
        String id = registeredId();
        mvc.perform(get(BASE).param("status", "WAIT_INSTALL").with(admin(TENANT_GENERAL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].stationId").value(id))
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
    @DisplayName("F-STN-03 종료 예정 시각 직전까지는 원본의 등록 허용을 따른다")
    void acceptsBeforeScheduledEnd() throws Exception {
        var source = endingTenant(true).put("checkedAt", "2026-12-19T11:29:59+09:00");
        when(tenant.status(null)).thenReturn(source);
        assertSingleChange(registeredId(), 1, "WAIT_INSTALL");
    }

    @Test
    @DisplayName("F-STN-03·12 모순된 종료 응답이 기존 지자체 사본에 영구 차단을 남기지 않는다")
    void rejectsContradictoryEndBeforeUpdatingSnapshot() throws Exception {
        snapshots.execute(tenantStatus("ACTIVE", 3), true);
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
        snapshots.execute(ended, true);
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 5));
        register(REGISTRATION)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_REGISTRATION_BLOCKED"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E3 같은 적용 번호의 실제 상태가 다르면 자료를 저장하지 않는다")
    void refusesInconsistentStatus() throws Exception {
        snapshots.execute(tenantStatus("PAUSED", 4), true);
        when(tenant.status(null)).thenReturn(tenantStatus("ACTIVE", 4));
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E4 행정구역 기준표가 비어 있으면 입력 오류와 구분하고 등록하지 않는다")
    void rejectsMissingAreaData() throws Exception {
        jdbc.sql("DELETE FROM admin_area WHERE district_code='11110'").update();
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_AREA_UNAVAILABLE"));
        verifyNoInteractions(tenant);
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-03 E3 지자체 미응답은 등록하지 않고 같은 키로 다시 요청하면 등록 가능 여부를 재확인한다")
    void retriesAfterTenantFailure() throws Exception {
        when(tenant.status(null))
                .thenThrow(new BusinessException(StationErrorCode.STN_TENANT_UNAVAILABLE))
                .thenReturn(tenantStatus("ACTIVE", 3));
        register(REGISTRATION)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_TENANT_UNAVAILABLE"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM station").query(Integer.class).single())
                .isZero();
        assertNoChanges();
        String id = registeredId();
        assertSingleChange(id, 1, "WAIT_INSTALL");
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

    @Test
    @DisplayName("F-STN-02 E4 관할 MASTER는 운영 중지 적용 번호가 일치할 때 마지막 반납처를 긴급 중지할 수 있다")
    void pausesLastReturnStationInEmergency() throws Exception {
        operatingStation();
        JsonNode paused = tenantStatus("PAUSED", 4);
        snapshots.execute(paused, true);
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
        snapshots.execute(tenantStatus("PAUSED", 6), true);
        when(tenant.status(null)).thenReturn(tenantStatus("PAUSED", 4));
        change(STATION, TENANT_MASTER, EMERGENCY)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STN_EMERGENCY_NOT_ALLOWED"));
        assertNoChanges();
    }

    @Test
    @DisplayName("F-STN-02 E4 관할 GENERAL에게는 마지막 반납처 긴급 중지 권한이 없다")
    void forbidsGeneralEmergency() throws Exception {
        operatingStation();
        snapshots.execute(tenantStatus("PAUSED", 4), true);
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
        snapshots.execute(tenantStatus("ACTIVE", 3), true);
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
}
