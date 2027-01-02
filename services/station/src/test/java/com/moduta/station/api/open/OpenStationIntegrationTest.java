package com.moduta.station.api.open;

import static com.moduta.common.core.service.ServiceModule.TENANT;
import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static com.moduta.station.domain.StationErrorCode.STN_MAP_UNAVAILABLE;
import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.station.application.map.SearchStations;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.application.port.TenantStatusCache;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-01 시민 지도에서 대여소 찾기. 공개 API 응답을 PostgreSQL의 화면 경계·재고·설치 정보와 대조한다. */
@IntegrationTest
@SpringBootTest(properties = "moduta.station.import-start-delay=PT1H")
@AutoConfigureMockMvc
class OpenStationIntegrationTest {
    private static final String MAP = "/station/maps";
    private static final String SEARCH = "/station/searches";
    private static final String DETAIL = "/station/stations/{stationId}";
    private static final String PREFIX = "001-0193d4e7-1da0-7fa4-a501-f4c7b163";

    @Autowired
    MockMvc mvc;

    @Autowired
    org.springframework.context.ApplicationEventPublisher publisher;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    SearchStations search;

    @MockitoBean
    TenantStatusCache cache;

    @MockitoBean
    TenantQuery tenant;

    @BeforeEach
    void setUp() {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
        when(cache.find("001")).thenReturn(Optional.of(visibility("ACTIVE", true)));
    }

    @Test
    @DisplayName("F-STN-01 기본 비로그인 지도는 화면 양 끝의 운영·중지 지점을 번호순으로 제공하고 대기·폐쇄는 숨긴다")
    void showsPublicPointsAndGuidance() throws Exception {
        station(2, "북동역", "PAUSED", 20, 20);
        station(1, "남서역", "OPERATING", 0, 0);
        station(3, "대기", "WAIT_INSTALL", 10, 11);
        station(4, "폐쇄", "CLOSED", 10, 12);
        station(5, "화면 밖", "OPERATING", 21, 20);
        beacon(1);
        jdbc.sql("INSERT INTO tenant_snapshot (region_name, info_change_no) VALUES ('가람시', 1)")
                .update();
        jdbc.sql("""
                INSERT INTO station_inventory (station_id, available_count, stock_revision, stock_changed_at, applied_at)
                VALUES (:one, 14, 1, '2026-12-18 01:00Z', '2026-12-18 01:02Z'), (:two, 0, NULL, NULL, now())
                """).param("one", id(1)).param("two", id(2)).update();

        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.page.mode").value("POINTS"))
                .andExpect(jsonPath("$.page.hasMore").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.page.size").value(500))
                .andExpect(jsonPath("$.page.nextCursor").hasJsonPath())
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist())
                .andExpect(jsonPath("$.page.tenantGuide").value("NORMAL"))
                .andExpect(jsonPath("$.page.hasReturnStation").value(true))
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].stationId").value(id(1)))
                .andExpect(jsonPath("$.data[0].tenantId").value("001"))
                .andExpect(jsonPath("$.data[0].tenantName").value("가람시"))
                .andExpect(jsonPath("$.data[0].tenantGuide").value("NORMAL"))
                .andExpect(jsonPath("$.data[0].returnAllowed").value(true))
                .andExpect(jsonPath("$.data[0].inventory.status").value("CURRENT"))
                .andExpect(jsonPath("$.data[0].inventory.availableCount").value(14))
                .andExpect(jsonPath("$.data[0].inventory.stockChangedAt").value("2026-12-18T10:00:00+09:00"))
                .andExpect(jsonPath("$.data[0].address").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data[1].stationName").value("북동역"))
                .andExpect(jsonPath("$.data[1].returnAllowed").value(false))
                .andExpect(jsonPath("$.data[1].inventory.status").value("INITIAL"))
                .andExpect(jsonPath("$.data[1].inventory.availableCount").value(0));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-STN-01 A1 이름 검색은 공백을 제거하고 화면 밖도 찾으며 %·_를 일반 문자로 비교한다")
    void searchesLiteralNamesBeyondMap() throws Exception {
        station(1, "가람%_역", "OPERATING", 37, 127);
        station(2, "가람역", "PAUSED", 37, 127);
        station(3, "가람%_역", "CLOSED", 37, 127);
        station(4, "가람%_역", "WAIT_INSTALL", 37, 127);
        beacon(1);
        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.page.hasReturnStation").value(true));
        search("   %_역  ")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.hasMore").value(false))
                .andExpect(jsonPath("$.page.mode").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].tenantName").hasJsonPath())
                .andExpect(jsonPath("$.data[0].tenantName").doesNotExist())
                .andExpect(jsonPath("$.data[0].stationId").value(id(1)));
        search("다른 이름")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.page.hasReturnStation").value(true));
    }

    @Test
    @DisplayName("F-STN-01 A1·A2 500곳까지 개별 표시하고 501곳은 경계 안팎을 구별해 전부 묶되 검색은 500곳만 보낸다")
    void distinguishesMapAndSearchLimits() throws Exception {
        // 남서쪽 첫 칸 498곳. 두 번째 칸의 시작점과 마지막 칸의 북동 경계를 따로 넣는다.
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude,
                                     district_code, admin_dong_code, rack_count, status)
                SELECT :prefix || lpad(i::text, 4, '0'), '가람역', '가람로', 0, 0,
                       '11110', '1111051500', 12, 'OPERATING'
                  FROM generate_series(1, 498) i
                """).param("prefix", PREFIX).update();
        station(499, "가람역", "PAUSED", 1, 1);
        station(500, "가람역", "OPERATING", 20, 20);
        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.page.mode").value("POINTS"))
                .andExpect(jsonPath("$.data.length()").value(500));
        search("가람")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.hasMore").value(false))
                .andExpect(jsonPath("$.data.length()").value(500));
        station(501, "가람역", "OPERATING", 19, 19);
        var response = map().andExpect(status().isOk())
                .andExpect(jsonPath("$.page.mode").value("CLUSTERS"))
                .andExpect(jsonPath("$.page.size").value(400))
                .andExpect(jsonPath("$.page.tenantGuide").value("NORMAL"))
                .andExpect(jsonPath("$.data.length()").value(3))
                .andExpect(jsonPath("$.data[0].stationCount").value(498))
                .andExpect(jsonPath("$.data[1].stationCount").value(1))
                .andExpect(jsonPath("$.data[2].stationCount").value(2))
                .andExpect(jsonPath("$.data[2].latitude").value(19.5))
                .andExpect(jsonPath("$.data[2].longitude").value(19.5))
                .andReturn()
                .getResponse();
        for (var cluster : json.readTree(response.getContentAsByteArray()).path("data")) {
            assertThat(cluster.size()).isEqualTo(3);
        }
        search("가람")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.hasMore").value(true))
                .andExpect(jsonPath("$.page.size").value(500))
                .andExpect(jsonPath("$.data.length()").value(500))
                .andExpect(jsonPath("$.data[499].stationId").value(id(500)));
    }

    @Test
    @DisplayName("F-STN-01 A2 화면 400칸이 모두 찼을 때 지도에는 각 칸의 평균 좌표와 개수만 남긴다")
    void capsAtFourHundredClusters() throws Exception {
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude,
                                     district_code, admin_dong_code, rack_count, status)
                SELECT :prefix || lpad(i::text, 4, '0'), '가람역', '가람로', (i / 20) % 20, i % 20,
                       '11110', '1111051500', 12, 'OPERATING'
                  FROM generate_series(0, 799) i
                """).param("prefix", PREFIX).update();
        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(400))
                .andExpect(jsonPath("$.data[399].latitude").value(19))
                .andExpect(jsonPath("$.data[399].longitude").value(19))
                .andExpect(jsonPath("$.data[399].stationCount").value(2));
    }

    @Test
    @DisplayName("F-STN-01 상세·E2 일시 중지 상세는 제공하고 관할 밖·폐쇄·설치 대기·누락 지점은 숨긴다")
    void readsOnlyLocalPublicDetails() throws Exception {
        station(1, "가람역", "PAUSED", 10, 12);
        station(2, "폐쇄", "CLOSED", 10, 12);
        station(3, "대기", "WAIT_INSTALL", 10, 12);
        beacon(1);
        detail(id(1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.stationId").value(id(1)))
                .andExpect(jsonPath("$.data.tenantId").value("001"))
                .andExpect(jsonPath("$.data.address").value("가람로"))
                .andExpect(jsonPath("$.data.latitude").value(10))
                .andExpect(jsonPath("$.data.longitude").value(12))
                .andExpect(jsonPath("$.data.rackCount").value(12))
                .andExpect(jsonPath("$.data.status").value("PAUSED"))
                .andExpect(jsonPath("$.data.hasReturnStation").value(false))
                .andExpect(jsonPath("$.data.returnAllowed").value(false))
                .andExpect(jsonPath("$.data.operatingHours").hasJsonPath())
                .andExpect(jsonPath("$.data.operatingHours").doesNotExist())
                .andExpect(jsonPath("$.data.closedDays").hasJsonPath())
                .andExpect(jsonPath("$.data.closedDays").doesNotExist())
                .andExpect(jsonPath("$.data.districtCode").doesNotHaveJsonPath())
                .andExpect(jsonPath("$.data.stationVersion").doesNotHaveJsonPath());
        for (var id : new String[] {id(2), id(3), id(4), id(1).replace("001-", "002-"), "invalid"}) {
            detail(id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("STN_PUBLIC_STATION_NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("F-STN-01 E1·E2 공개 여부를 요청마다 확인해 숨겨진 지역의 목록과 공개 상세를 구분한다")
    void checksVisibilityEveryTime() throws Exception {
        station(1, "가람역", "OPERATING", 1, 1);
        beacon(1);
        when(cache.find("001"))
                .thenReturn(Optional.of(visibility("PAUSED", true)))
                .thenReturn(Optional.of(visibility("READY", false)));
        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.page.tenantGuide").value("SUSPENDED_RETURN_ONLY"))
                .andExpect(jsonPath("$.data[0].tenantGuide").value("SUSPENDED_RETURN_ONLY"));
        search("가람")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STN_MAP_HIDDEN"));
        detail(id(1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("STN_PUBLIC_STATION_NOT_FOUND"));
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-STN-01 E3 지역 확인 불가 시 트랜잭션 밖에서 원본을 한 번만 확인하고 실패하면 503을 반환한다")
    void reportsUnavailableWhenBothFail() throws Exception {
        when(cache.find("001")).thenReturn(Optional.empty());
        when(tenant.status(null)).thenAnswer(call -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive())
                    .isFalse();
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        });
        map().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_MAP_UNAVAILABLE"));
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-01 E3 첫 상태 통지 오류로 이름만 남은 사본도 원본을 확인하기 전까지 공개하지 않는다")
    void verifiesPendingFirstStatus() throws Exception {
        jdbc.sql("""
                INSERT INTO tenant_snapshot(region_name, info_change_no, needs_reconciliation, reconciliation_version)
                VALUES ('가람시', 1, true, 1)
                """).update();
        when(tenant.status(null)).thenThrow(new BusinessException(STN_TENANT_UNAVAILABLE));
        map().andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_MAP_UNAVAILABLE"));
        verify(tenant).status(null);
    }

    @Test
    @DisplayName("F-STN-01 E3 철거된 비콘은 반납처에서 제외하고 반납처 조회 실패는 0곳으로 처리하지 않는다")
    void distinguishesNoReturnFromLookupFailure() throws Exception {
        station(1, "가람역", "OPERATING", 3, 3);
        beacon(1);
        jdbc.sql("UPDATE beacon SET removed_at = now()").update();
        map().andExpect(status().isOk())
                .andExpect(jsonPath("$.page.hasReturnStation").value(false))
                .andExpect(jsonPath("$.data[0].returnAllowed").value(true));
        transaction.executeWithoutResult(tx -> {
            jdbc.sql("CREATE TEMP TABLE beacon (station_id text) ON COMMIT DROP")
                    .update();
            assertThatThrownBy(() -> search.execute("가람"))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(STN_MAP_UNAVAILABLE));
            tx.setRollbackOnly();
        });
    }

    @Test
    @DisplayName("F-STN-01 E4 검색어를 생략하거나 공백만 입력하면 전체 목록을 반환하지 않는다")
    void rejectsBlankQueries() throws Exception {
        mvc.perform(get(SEARCH).with(gateway()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_QUERY_REQUIRED"));
        search(" \t　")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_QUERY_REQUIRED"));
        verifyNoInteractions(cache, tenant);
    }

    @Test
    @DisplayName("F-STN-01 E6 내부 인증이 없거나 요청 지역이 다르면 조회 전에 거절한다")
    void protectsRegion() throws Exception {
        mvc.perform(get(SEARCH).param("q", "가람")).andExpect(status().isUnauthorized());
        mvc.perform(get(SEARCH)
                        .param("q", "가람")
                        .with(TrustedRequests.fromGateway().tenant(DAEJEON)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(cache, tenant);
    }

    @Test
    @DisplayName("F-STN-01 E7 실재고 0대, 갱신 지연, 사본 조회 실패를 구분하고 다른 항목은 표시한다")
    void keepsRealZeroAndHidesMissingQuantities() throws Exception {
        for (int i = 1; i <= 3; i++) station(i, "가람역", "OPERATING", 10, i);
        jdbc.sql("""
                INSERT INTO station_inventory (station_id, available_count, stock_revision, stock_changed_at,
                                               applied_at, required_revision)
                VALUES (:one, 0, 1, now(), now(), NULL), (:two, 6, 2, now(), now(), 3)
                """).param("one", id(1)).param("two", id(2)).update();
        search("가람")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].inventory.status").value("CURRENT"))
                .andExpect(jsonPath("$.data[0].inventory.availableCount").value(0))
                .andExpect(jsonPath("$.data[1].inventory.status").value("DELAYED"))
                .andExpect(jsonPath("$.data[1].inventory.availableCount").doesNotExist())
                .andExpect(jsonPath("$.data[1].inventory.appliedAt").isNotEmpty())
                .andExpect(jsonPath("$.data[2].inventory.status").value("READ_FAILED"))
                .andExpect(jsonPath("$.data[2].inventory.availableCount").doesNotExist());
        detail(id(2))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.inventory.status").value("DELAYED"));
    }

    @ParameterizedTest
    @CsvSource({
        "1,0,1,2",
        "1,0,0,2",
        "0,2,1,2",
        "0,3,1,2",
        "-90.00000001,0,1,2",
        "0,-181,1,2",
        "0,0,91,2",
        "0,0,1,181",
        "NaN,0,1,2",
        ",0,1,2",
        "0,0,1,1e999999999"
    })
    @DisplayName("F-STN-01 입력 경계 누락·역전·범위 초과·잘못된 숫자는 조회 전에 거절한다")
    void rejectsInvalidBounds(String south, String west, String north, String east) throws Exception {
        var request = get(MAP).param("west", west)
                .param("north", north)
                .param("east", east)
                .with(gateway());
        if (south != null) request.param("south", south);
        mvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
        verifyNoInteractions(cache, tenant);
    }

    private void station(int number, String name, String status, int latitude, int longitude) {
        jdbc.sql("""
                INSERT INTO station (station_id, station_name, address, latitude, longitude,
                                     district_code, admin_dong_code, rack_count, status)
                VALUES (:id, :name, '가람로', :lat, :lon, '11110', '1111051500', 12, :status)
                """)
                .param("id", id(number))
                .param("name", name)
                .param("lat", latitude)
                .param("lon", longitude)
                .param("status", status)
                .update();
    }

    private void beacon(int number) {
        jdbc.sql("INSERT INTO beacon (beacon_id, station_id, installed_at) VALUES ('001-B001', :id, now())")
                .param("id", id(number))
                .update();
    }

    private static String id(int number) {
        return PREFIX + "%04d".formatted(number);
    }

    private static TrustedRequests gateway() {
        return TrustedRequests.fromGateway().tenant(SEOUL);
    }

    private ResultActions map() throws Exception {
        return mvc.perform(get(MAP).param("south", "0")
                .param("west", "0")
                .param("north", "20")
                .param("east", "20")
                .with(gateway()));
    }

    private ResultActions search(String q) throws Exception {
        return mvc.perform(get(SEARCH).param("q", q).with(gateway()));
    }

    private ResultActions detail(String id) throws Exception {
        return mvc.perform(get(DETAIL, id).with(gateway()));
    }

    private JsonNode visibility(String status, boolean visible) {
        return json.readTree("""
                {"tenantId":"001","operationStatus":"%s","flags":{"isMapVisible":%b},
                 "appliedNo":3,"latestChangeNo":3}
                """.formatted(status, visible));
    }

    @Autowired
    com.moduta.station.application.stock.ReceiveStock stock;

    @Autowired
    com.moduta.station.api.internal.ReadinessController checks;

    private void updateStock(int seq, int count, boolean resend) {
        stock.execute(message(seq, count, resend));
    }

    private String message(int seq, int count, boolean resend) {
        return """
 {"eventId":"0193d4e7-1da0-7fa4-a501-f4c7b163%04d","eventType":"EV-RNT-05","schemaVersion":1,"tenantId":"001","payload":{"stationId":"%s","stockSeq":%d,"availableCount":%d,"isResend":%s,"changedAt":"2026-12-28T00:00:00Z"}}
 """.formatted(seq * 100 + count * 2 + (resend ? 1 : 0), id(1), seq, count, resend);
    }

    @Test
    @DisplayName("F-STN-06·07 동일 차수 충돌과 재계산, 이전 차수 무시, 다른 지역 차단")
    void reconcileCount() {
        station(1, "테스트역", "OPERATING", 10, 10);
        assertThat(checks.check("001").data().operatingStationCount()).isZero();
        beacon(1);
        assertThat(checks.check("001").data().availableStationCount()).isNull();
        jdbc.sql("insert into station_inventory(station_id,available_count,applied_at) values(?,0,now())")
                .param(id(1))
                .update();
        updateStock(2, 4, false);
        updateStock(2, 4, false);
        updateStock(1, 0, true);
        assertThat(checks.check("001").data().availableStationCount()).isOne();
        updateStock(2, 0, false);
        assertThat(checks.check("001").data().availableStationCount()).isNull();
        assertThat(jdbc.sql("select available_count from station_inventory")
                        .query(Integer.class)
                        .single())
                .isEqualTo(4);
        updateStock(2, 3, true);
        updateStock(2, 0, false);
        assertThat(checks.check("001").data().availableStationCount()).isOne();
        updateStock(3, 0, false);
        assertThat(checks.check("001").data().availableStationCount()).isZero();
        assertThatThrownBy(() -> checks.check("002")).isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("F-STN-06 저장 실패 차수보다 낮은 값으로 복구하지 않고 미등록 지점의 원문은 보류한다")
    void repairWatermark() {
        updateStock(1, 1, false);
        assertThat(jdbc.sql("select count(*) from deferred_event where status='PENDING'")
                        .query(Integer.class)
                        .single())
                .isOne();
        station(1, "시험역", "OPERATING", 1, 1);
        beacon(1);
        jdbc.sql("insert into station_inventory(station_id,available_count,applied_at) values(?,0,now())")
                .param(id(1))
                .update();
        assertThat(jdbc.sql("select previous_count is null from deferred_event")
                        .query(Boolean.class)
                        .single())
                .isTrue();
        transaction.executeWithoutResult(tx ->
                publisher.publishEvent(new com.moduta.station.application.beacon.RecoverInspections.Registered(id(1))));
        assertThat(jdbc.sql("select status from deferred_event")
                        .query(String.class)
                        .single())
                .isEqualTo("APPLIED");
        stock.defer("""
 {"eventId":"0193d4e7-1da0-7fa4-a501-f4c7b1639000","eventType":"EV-RNT-05","schemaVersion":1,"tenantId":"001","payload":{"stationId":"%s","stockSeq":4,"availableCount":2,"isResend":false,"changedAt":"2026-12-28T00:00:00Z"}}
 """.formatted(id(1)), false);
        updateStock(3, 1, false);
        assertThat(checks.check("001").data().availableStationCount()).isNull();
        updateStock(5, 2, false);
        assertThat(checks.check("001").data().availableStationCount()).isOne();
        assertThat(jdbc.sql("select count(*) from deferred_event where status='PENDING'")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Autowired
    com.moduta.station.application.stock.RecoverStock recover;

    @Test
    @DisplayName("F-STN-06 동일 수량 재전송은 두 시각을 보존하고 이전 차수 보류도 마감한다")
    void sameStock() {
        station(1, "시험역", "OPERATING", 1, 1);
        jdbc.sql("insert into station_inventory(station_id,available_count,applied_at) values(?,0,now())")
                .param(id(1))
                .update();
        updateStock(2, 4, false);
        String sql = "select stock_changed_at,applied_at from station_inventory";
        var before = jdbc.sql(sql).query().singleRow();
        stock.execute(message(2, 4, true).replace("12-28", "12-29"));
        assertThat(jdbc.sql(sql).query().singleRow()).isEqualTo(before);
        stock.defer(message(1, 1, false), false);
        stock.defer(message(2, 4, false), false);
        recover.execute(null);
        assertThat(jdbc.sql("select count(*) from deferred_event where status='SUPERSEDED'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-STN-06 E5 잘못된 원문은 반영 불가로 마감하고 검색값을 자르지 않는다")
    void invalidStock() {
        new com.moduta.station.infra.event.consume.StockHandler(stock)
                .consume(message(1, 1, false)
                        .replace("\"tenantId\":\"001\",", "")
                        .replace(id(1), "x".repeat(41)));
        assertThat(jdbc.sql(
                                "select status from deferred_event where reported_region is null and reported_station_id is null and resolved_at is not null")
                        .query(String.class)
                        .single())
                .isEqualTo("UNPROCESSABLE");
    }

    @Test
    @DisplayName("F-STN-06 저장 실패는 보류 기록 후 재시도를 위해 예외를 전달한다")
    void failedStock() {
        var receiver = org.mockito.Mockito.mock(com.moduta.station.application.stock.ReceiveStock.class);
        var failure = new org.springframework.dao.DataAccessResourceFailureException("test");
        org.mockito.Mockito.doThrow(failure).when(receiver).execute("test");
        assertThatThrownBy(() -> new com.moduta.station.infra.event.consume.StockHandler(receiver).consume("test"))
                .isSameAs(failure);
        org.mockito.Mockito.verify(receiver).defer("test", false);
    }

    @Test
    @DisplayName("API-STN-14 관할 집계와 타 지역 거절")
    void readinessHttp() throws Exception {
        var url = "/internal/station/readiness-checks";
        mvc.perform(get(url).with(fromService(TENANT).tenant(SEOUL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.operatingStationCount").value(0));
        mvc.perform(get(url).with(fromService(TENANT).tenant(DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
    }
}
