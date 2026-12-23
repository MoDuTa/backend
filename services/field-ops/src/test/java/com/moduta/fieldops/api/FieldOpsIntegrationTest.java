package com.moduta.fieldops.api;

import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.core.user.UserRole.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.fieldops.application.copy.*;
import com.moduta.fieldops.domain.copy.CopyTarget;
import com.moduta.fieldops.infra.client.*;
import com.moduta.fieldops.infra.event.consume.ReferenceChangeHandler;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-01·02·11 실제 지역 스키마에서 요청, 동시 변경, 사본의 원자성을 검증한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class FieldOpsIntegrationTest {
    static final String A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
            B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052",
            C = "0193d4e7-1da0-7fa4-a501-f4c7b1632053";
    static final String ROOT = "/admin/field-ops",
            CENTERS = ROOT + "/centers",
            DRIVERS = ROOT + "/drivers",
            AREAS = ROOT + "/admin-areas";
    static final String GU = "DISTRICT:01000", DONG = "DONG:9999911111", OTHER = "DONG:9999911112";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    ReferenceChangeHandler events;

    @Autowired
    ReconcileCopies sync;

    @MockitoBean
    StationHttpClient station;

    @MockitoBean
    AccountHttpClient account;

    @MockitoBean
    BikeHttpClient bike;

    static TrustedRequests admin() {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(TENANT_GENERAL, C)
                .userTenant(SEOUL);
    }

    void sql(String query, Object... args) {
        jdbc.sql(query).params(args).update();
    }

    int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }

    String value(String query) {
        return jdbc.sql(query).query(String.class).single();
    }

    JsonNode page(String items, String cursor) {
        return json.readTree("{\"data\":[" + items + "],\"page\":{\"size\":5000,\"nextCursor\":"
                + (cursor == null ? "null" : "\"" + cursor + "\"") + "}}");
    }

    static String row(String code, boolean active) {
        return """
                {"districtCode":"01000","districtName":"테스트구","adminDongCode":"%s","adminDongName":"테스트동","isActive":%s}
                """.formatted(code, active);
    }

    @BeforeEach
    void prepare() {
        for (String table : List.of(
                "task_assignment_change",
                "task_bike",
                "visit_task",
                "visit",
                "driver_session",
                "driver_stop_lock",
                "driver",
                "station_copy",
                "center_region",
                "region_district",
                "center_state",
                "center_copy",
                "copy_sync",
                "assignment_audit")) sql("delete from " + table);
        for (String id : List.of(A, B))
            sql(
                    "insert into center_copy(center_id,center_name,address,latitude,longitude,use_status,center_version) values(?,?,'센터길',37,127,'ENABLED',1)",
                    id,
                    id);
        sql(
                "insert into driver(driver_id,driver_name,account_status,account_version) values('d1','가','ACTIVE',1),('d2','나','ACTIVE',1)");
        sql(
                "insert into station_copy(station_id,district_code,admin_dong_code,latitude,longitude,rack_count,status,station_version) values('s','01000','9999911111',37,127,10,'OPERATING',1)");
        when(station.areas(null)).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            return page(row("9999911111", true), "more");
        });
        when(station.areas("more")).thenReturn(page(row("9999911112", true) + "," + row("9999911113", false), null));
    }

    ResultActions regions(String id, String... codes) throws Exception {
        var items = Arrays.stream(codes)
                .map(it -> Map.of("regionLevel", it.split(":", 2)[0], "regionCode", it.split(":", 2)[1]))
                .toList();
        return mvc.perform(put(CENTERS + "/" + id + "/regions")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("regions", items))));
    }

    ResultActions assign(String driver, String center) throws Exception {
        return mvc.perform(patch(DRIVERS + "/" + driver + "/center")
                .with(admin())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("centerId", center))));
    }

    @Test
    @DisplayName("F-FOP-01 대여소 없는 동과 비활성 동을 포함하고 조회와 저장은 매번 첫 페이지부터 읽는다")
    void fullTable() throws Exception {
        mvc.perform(get(AREAS).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.size").value(3))
                .andExpect(jsonPath("$.data[1].assignedCenterId").value(org.hamcrest.Matchers.nullValue()));
        regions(A, OTHER)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationCount").value(0))
                .andExpect(jsonPath("$.data.regions[0].districtCode").value("01000"));
        mvc.perform(get(AREAS + "?isActive=true").with(admin()))
                .andExpect(jsonPath("$.page.size").value(2))
                .andExpect(jsonPath("$.data[1].assignedCenterId").value(A))
                .andExpect(jsonPath("$.data[1].assignedLevel").value("DONG"));
        verify(station, times(3)).areas(null);
        verify(station, times(3)).areas("more");
    }

    @Test
    @DisplayName("F-FOP-01 자치구 전체와 일부 동 전환, 재요청과 빈 목록의 감사 기록")
    void replacement() throws Exception {
        regions(A, GU)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationCount").value(1));
        regions(A, GU).andExpect(status().isOk());
        assertThat(count("assignment_audit")).isOne();
        regions(A, DONG).andExpect(status().isOk());
        regions(B, OTHER).andExpect(status().isOk());
        regions(A, GU)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_REGION_DUPLICATED"));
        assertThat(count("center_region")).isEqualTo(2);
        regions(A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationCount").value(0));
        assertThat(count("assignment_audit")).isEqualTo(4);
        assertThat(value("select request_id from assignment_audit limit 1")).isNotBlank();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DONG:9999911113", "DONG:1234500000", "DISTRICT:1234", "DONG:01000", "GU:01000"})
    @DisplayName("F-FOP-01 비활성·미등록·단위와 자릿수 오류")
    void invalid(String input) throws Exception {
        regions(A, input)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_REGION_CODE_INVALID"));
        assertThat(count("assignment_audit")).isZero();
    }

    @Test
    @DisplayName("F-FOP-01 동일 코드와 상하위 중복 선택을 모두 거절한다")
    void overlap() throws Exception {
        regions(A, GU, DONG).andExpect(status().isConflict());
        regions(A, DONG, DONG).andExpect(status().isConflict());
        regions(A, GU).andExpect(status().isOk());
        regions(B, DONG).andExpect(status().isConflict());
        regions(B, GU).andExpect(status().isConflict());
    }

    @Test
    @DisplayName("F-FOP-01 두 관리자가 자치구와 하위 동을 동시에 저장하면 한 요청만 성공한다")
    void racing() throws Exception {
        var barrier = new CyclicBarrier(2);
        when(station.areas("more")).thenAnswer(inv -> {
            barrier.await(10, TimeUnit.SECONDS);
            return page(row("9999911112", true), null);
        });
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> regions(A, GU).andReturn().getResponse().getStatus());
            var two =
                    pool.submit(() -> regions(B, DONG).andReturn().getResponse().getStatus());
            assertThat(List.of(one.get(20, TimeUnit.SECONDS), two.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(count("center_region")).isOne();
        assertThat(count("assignment_audit")).isOne();
    }

    @Test
    @DisplayName("F-FOP-01 STN-18 중간 실패는 전체 조회와 저장을 차단하고 기존 배정을 보존한다")
    void unavailable() throws Exception {
        regions(A, GU).andExpect(status().isOk());
        when(station.areas("more")).thenThrow(new IllegalStateException("cursor expired"));
        mvc.perform(get(AREAS).with(admin())).andExpect(status().isServiceUnavailable());
        regions(A)
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("FOP_AREA_UNAVAILABLE"));
        assertThat(value("select center_id from station_copy")).isEqualTo(A);
        assertThat(count("assignment_audit")).isOne();
    }

    @Test
    @DisplayName("F-FOP-01 화면 조회 후 저장 시점에 비활성화된 동은 편입하지 않는다")
    void revalidation() throws Exception {
        mvc.perform(get(AREAS).with(admin())).andExpect(status().isOk());
        when(station.areas("more")).thenReturn(page(row("9999911112", false), null));
        regions(A, OTHER).andExpect(status().isBadRequest());
        assertThat(count("center_region")).isZero();
    }

    @Test
    @DisplayName("F-FOP-01 작업 중 이관 대기, 미착수 방문·작업 해제, 최종 완료 시 새 담당 센터로 이동")
    void transfer() throws Exception {
        regions(A, GU).andExpect(status().isOk());
        sql("update driver set center_id=?,active_session_id=driver_id", A);
        sql(
                "insert into driver_session(session_id,driver_id,center_id,started_at) select driver_id,driver_id,center_id,now() from driver");
        sql("""
                insert into visit(visit_id,driver_id,session_id,center_id,place_type,station_id,visit_seq,status,origin,plan_version,started_at)
                values('v1','d1','d1',?,'STATION','s',1,'WORKING','AUTO',1,now()),('v2','d2','d2',?,'STATION','s',1,'PLANNED','AUTO',1,null)
                """, A, A);
        sql(
                "insert into visit_task(task_id,center_id,station_id,work_type,visit_id,assigned_qty,priority,origin) values('t',?,'s','NORMAL_COLLECT','v2',1,1,'AUTO')",
                A);
        regions(A)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.transferPendingStationIds[0]").value("s"))
                .andExpect(jsonPath("$.data.releasedVisitCount").value(1));
        assertThat(value("select status from visit_task")).isEqualTo("CANCELED");
        assertThat(value("select change_type from task_assignment_change")).isEqualTo("RELEASE");
        regions(B, GU)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.releasedVisitCount").value(0));
        mvc.perform(get(CENTERS + "/" + A).with(admin()))
                .andExpect(jsonPath("$.data.stations[0].isTransferPending").value(true));
        sql("update visit set status='DONE',closed_at=now() where visit_id='v1'");
        assertThat(value("select center_id from station_copy where not is_transfer_pending"))
                .isEqualTo(B);
    }

    @Test
    @DisplayName("F-FOP-01·02 권한, 관할 및 존재하지 않거나 중지된 센터")
    void authorization() throws Exception {
        mvc.perform(get(CENTERS)
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(DRIVER, C)
                                .userTenant(SEOUL)))
                .andExpect(status().isForbidden());
        mvc.perform(get(AREAS)
                        .with(TrustedRequests.fromGateway()
                                .tenant(SEOUL)
                                .user(TENANT_MASTER, C)
                                .userTenant(DAEJEON)))
                .andExpect(status().isForbidden());
        mvc.perform(get(CENTERS)
                        .with(TrustedRequests.fromGateway()
                                .tenant(DAEJEON)
                                .user(TENANT_MASTER, C)
                                .userTenant(DAEJEON)))
                .andExpect(status().isForbidden());
        mvc.perform(get(CENTERS + "/" + C).with(admin())).andExpect(status().isNotFound());
        assign("unknown", A).andExpect(status().isNotFound());
        assign("d1", C).andExpect(status().isNotFound());
        sql("update center_copy set use_status='DISABLED' where center_id=?", A);
        regions(A, GU).andExpect(status().isConflict());
        assign("d1", A).andExpect(status().isConflict());
        mvc.perform(get(CENTERS + "?useStatus=DISABLED").with(admin()))
                .andExpect(jsonPath("$.page.size").value(1));
    }

    @Test
    @DisplayName("F-FOP-02 최초 배정, 멱등 재요청과 소속 변경에 맞게 용량과 적재량을 집계한다")
    void driver() throws Exception {
        assign("d1", A).andExpect(status().isOk());
        assign("d1", A).andExpect(status().isOk());
        assign("d1", B).andExpect(status().isOk());
        assign("d2", B).andExpect(status().isOk());
        assertThat(count("assignment_audit")).isEqualTo(3);
        sql("update driver set active_session_id='work',normal_load=2,broken_load=3 where driver_id='d1'");
        mvc.perform(get(CENTERS).with(admin()))
                .andExpect(jsonPath("$.data[0].driverCount").value(0))
                .andExpect(jsonPath("$.data[1].workingDriverCount").value(1))
                .andExpect(jsonPath("$.data[1].loadCapacity").value(30))
                .andExpect(jsonPath("$.data[1].normalLoad").value(2));
        mvc.perform(get(DRIVERS + "?centerId=" + B + "&isWorking=true").with(admin()))
                .andExpect(jsonPath("$.data[0].extraCapacity").value(10))
                .andExpect(jsonPath("$.data[0].isWorking").value(true));
    }

    @ParameterizedTest
    @ValueSource(strings = {"normal_load=1", "broken_load=1", "pending_load=1", "active_session_id='w'"})
    @DisplayName("F-FOP-02 업무 세션, 정상·고장·처리 중 적재가 있으면 소속을 바꾸지 않는다")
    void busy(String update) throws Exception {
        sql("update driver set center_id=?," + update + " where driver_id='d1'", A);
        assign("d1", B)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_BUSY"));
        assertThat(count("assignment_audit")).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "account_status='STOPPING'",
                "account_status='STOPPED'",
                "lock_status='STOP_PENDING',stop_request_id='req'"
            })
    @DisplayName("F-FOP-02 중지·중지 처리 중·중지 잠금 기사의 배정을 거절한다")
    void stopped(String update) throws Exception {
        sql("update driver set " + update);
        assign("d1", A)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_DRIVER_NOT_ASSIGNABLE"));
    }

    @Test
    @DisplayName("F-FOP-02 기사 목록은 다음 페이지와 필터를 검증한다")
    void paging() throws Exception {
        var first = mvc.perform(get(DRIVERS + "?size=1").with(admin()))
                .andExpect(status().isOk())
                .andReturn();
        String cursor = json.readTree(first.getResponse().getContentAsByteArray())
                .path("page")
                .path("nextCursor")
                .asString();
        mvc.perform(get(DRIVERS + "?size=1&cursor=" + cursor).with(admin()))
                .andExpect(jsonPath("$.data[0].driverId").value("d2"));
        mvc.perform(get(DRIVERS + "?size=1&isWorking=true&cursor=" + cursor).with(admin()))
                .andExpect(status().isBadRequest());
        mvc.perform(get(DRIVERS + "?size=51").with(admin())).andExpect(status().isBadRequest());
    }

    EventEnvelope event(String type, String tenant, String data) {
        return new EventEnvelope(
                UUID.randomUUID(), type, 1, OffsetDateTime.now(java.time.ZoneOffset.UTC), tenant, json.readTree(data));
    }

    String driverRow(int version, String stop) {
        return """
                {"tenantId":"001","driverId":"d1","name":"변경","accountStatus":"ACTIVE","accountVersion":%d,"lastResumedStopRequestId":"%s"}
                """.formatted(version, stop);
    }

    String stationRow(int version, String status) {
        return """
                {"tenantId":"001","stationId":"001-%s","stationVersion":%d,"districtCode":"01000","adminDongCode":"9999911111","latitude":37,"longitude":127,"rackCount":10,"status":"%s"}
                """.formatted(C, version, status);
    }

    @Test
    @DisplayName("F-FOP-11 신규 운영 대여소 자동 편입과 역순·중복 이벤트 및 운영 중지")
    void stationChanges() throws Exception {
        regions(A, GU).andExpect(status().isOk());
        var e = event("EV-STN-01", "001", stationRow(2, "OPERATING"));
        events.station(e);
        events.station(e);
        events.station(event("EV-STN-01", "001", stationRow(1, "CLOSED")));
        assertThat(value("select center_id from station_copy where station_version=2"))
                .isEqualTo(A);
        events.station(event("EV-STN-01", "001", stationRow(3, "PAUSED")));
        assertThat(count("station_copy where center_id is null")).isOne();
    }

    @Test
    @DisplayName("F-FOP-11 기사 지역과 버전이 맞고 마지막 재개 번호가 같을 때만 잠금을 해제한다")
    void resume() {
        sql("update driver set lock_status='STOP_PENDING',stop_request_id='p' where driver_id='d1'");
        sql(
                "insert into driver_stop_lock(stop_request_id,driver_id,status,active_session_count,load_count,decided_at) values('p','d1','LOCKED',0,0,now())");
        events.driver(event("EV-ACC-05", "002", driverRow(4, "p")));
        events.driver(event("EV-ACC-05", "001", driverRow(2, "q")));
        events.driver(event("EV-ACC-05", "001", driverRow(1, "p")));
        assertThat(value("select lock_status from driver where driver_id='d1'")).isEqualTo("STOP_PENDING");
        events.driver(event("EV-ACC-05", "001", driverRow(3, "p")));
        assertThat(value("select lock_status from driver where driver_id='d1'")).isEqualTo("NORMAL");
        assertThat(value("select status from driver_stop_lock")).isEqualTo("RELEASED");
    }

    @Test
    @DisplayName("F-FOP-11 센터 이벤트는 최신 버전만 적용하고 다른 지역 본문을 거부한다")
    void centerChange() {
        String payload = """
                {"centerId":"%s","tenantId":"001","centerName":"가람","address":"센터로","latitude":37,"longitude":127,"useStatus":"DISABLED","centerVersion":2}
                """.formatted(A);
        events.center(event("EV-BIK-02", "001", payload));
        events.center(event("EV-BIK-02", "001", payload.replace("DISABLED", "ENABLED")));
        assertThat(value("select use_status from center_copy where center_version=2"))
                .isEqualTo("DISABLED");
        assertThatThrownBy(() -> events.center(event("EV-BIK-02", "001", payload.replace("001", "002"))))
                .isInstanceOf(com.moduta.common.event.consume.UnreadableEventException.class);
    }

    @Test
    @DisplayName("F-FOP-11 대조 누락 시 실패한 쪽부터 재시작하고 완료한 날에는 재실행하지 않는다")
    void resumeSync() {
        when(station.versions(null)).thenReturn(page("{\"stationId\":\"s\",\"stationVersion\":1}", "next"));
        when(station.versions("next")).thenReturn(page("{\"stationId\":\"001-" + C + "\",\"stationVersion\":2}", null));
        when(station.snapshots(any())).thenReturn(page("", null), page(stationRow(2, "OPERATING"), null));
        assertThatThrownBy(() -> sync.execute(CopyTarget.STATION)).isInstanceOf(IllegalStateException.class);
        assertThat(value("select resume_cursor from copy_sync")).isEqualTo("next");
        assertThat(count("station_copy")).isOne();
        sql("update copy_sync set last_run_on=null");
        sync.execute(CopyTarget.STATION);
        sync.execute(CopyTarget.STATION);
        verify(station).versions(null);
        verify(station, times(2)).versions("next");
        assertThat(count("station_copy")).isEqualTo(2);
        assertThat(count("copy_sync where resume_cursor is null and last_success_at is not null"))
                .isOne();
    }

    @Test
    @DisplayName("F-FOP-11 기사 사본 대조는 오래된 기사만 조회하고 저장 직전 최신 이벤트를 보호한다")
    void driverSync() {
        when(account.versions(null, 1000))
                .thenReturn(page(
                        "{\"driverId\":\"d1\",\"accountVersion\":2},{\"driverId\":\"d2\",\"accountVersion\":1}", null));
        when(account.driver("d1")).thenAnswer(inv -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            events.driver(event("EV-ACC-05", "001", driverRow(3, "p")));
            return json.readTree("{\"data\":" + driverRow(2, "p") + "}");
        });
        sync.execute(CopyTarget.DRIVER);
        verify(account, never()).driver("d2");
        assertThat(count("driver where account_version=3")).isOne();
    }

    @Test
    @DisplayName("F-FOP-11 센터 대조는 버전 차이와 누락만 요청하고 중지 상태도 반영한다")
    void centerSync() {
        when(bike.versions()).thenReturn(page("""
         {"centerId":"%s","centerVersion":1},{"centerId":"%s","centerVersion":2},{"centerId":"%s","centerVersion":1}
         """.formatted(A, B, C), null));
        String row = """
         {"tenantId":"001","centerId":"%s","centerVersion":%d,"centerName":"마을","address":"센터길","latitude":37,"longitude":127,"useStatus":"DISABLED"}
         """;
        when(bike.snapshots(List.of(B, C))).thenReturn(page(row.formatted(B, 2) + "," + row.formatted(C, 1), null));
        sync.execute(CopyTarget.CENTER);
        assertThat(count("center_copy where use_status='DISABLED'")).isEqualTo(2);
        assertThat(count("center_state")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-FOP-01 저장 도중 센터 중지 통지가 오면 잠금 뒤 다시 판정한다")
    void disabledDuringLookup() throws Exception {
        when(station.areas("more")).thenAnswer(inv -> {
            sql("update center_copy set use_status='DISABLED' where center_id=?", A);
            return page(row("9999911112", true), null);
        });
        regions(A, GU)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_CENTER_NOT_AVAILABLE"));
        assertThat(count("center_region")).isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"regions\":[null]}",
                "{\"regions\":[{\"regionLevel\":\"DISTRICT\",\"regionCode\":10000}]}"
            })
    @DisplayName("F-FOP-01 목록 누락과 숫자 코드는 기존 권역을 지우지 않는다")
    void invalidBody(String body) throws Exception {
        regions(A, GU).andExpect(status().isOk());
        mvc.perform(put(CENTERS + "/" + A + "/regions")
                        .with(admin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
        assertThat(count("center_region")).isOne();
    }

    @Test
    @DisplayName("F-FOP-02 동시에 같은 기사와 센터를 지정하면 최초 배정 이력만 남는다")
    void repeatedAssignment() throws Exception {
        var start = new CyclicBarrier(2);
        Callable<Integer> request = () -> {
            start.await(10, TimeUnit.SECONDS);
            return assign("d1", A).andReturn().getResponse().getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(request);
            var second = pool.submit(request);
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(200);
        }
        assertThat(count("assignment_audit")).isOne();
    }
}
