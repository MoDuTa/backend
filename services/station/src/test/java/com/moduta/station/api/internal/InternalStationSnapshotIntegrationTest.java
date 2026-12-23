package com.moduta.station.api.internal;

import static com.moduta.common.core.service.ServiceModule.*;
import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.web.testing.TrustedRequests.fromService;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.station.application.station.ListStationVersions;
import com.moduta.station.domain.StationErrorCode;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-11 사본 대조용 조회. STN-15~17의 관할, 버전과 이력 일치, 요청 개수 경계를 검증한다. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class InternalStationSnapshotIntegrationTest {
    private static final String VERSIONS = "/internal/station/station-versions";
    private static final String SNAPSHOTS = "/internal/station/snapshot-queries";
    private static final String BEACON = "/internal/station/beacons/stations";
    private static final String PREFIX = "001-0193d4e7-1da0-7fa4-a501-";
    private static final String OTHER = "002-0193d4e7-1da0-7fa4-a501-000000000001";
    private static final String INSTALLED = "001-B017";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    CursorCodec cursors;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    ListStationVersions versions;

    @BeforeEach
    void area() {
        jdbc.sql("""
                INSERT INTO admin_area (district_code, admin_dong_code, district_name, admin_dong_name, is_active)
                VALUES ('11110', '1111051500', '종로구', '청운효자동', true)
                """).update();
    }

    @Test
    @DisplayName("F-STN-11 API-STN-15 폐쇄 포함 5,000곳이면 끝나고 5,001번째 지점은 다음 쪽에서만 읽는다")
    void pagesByLastStationId() throws Exception {
        stations(5000);
        JsonNode first = body(mvc.perform(get(VERSIONS).with(rental())));
        assertThat(first.path("page").path("nextCursor").isNull()).isTrue();
        assertThat(first.path("page").path("size").asInt()).isEqualTo(5000);
        assertThat(first.path("data").size()).isEqualTo(5000);
        assertThat(first.path("data").path(0).size()).isEqualTo(2);
        assertThat(first.path("data").path(0).path("stationId").asString()).isEqualTo(id(1));
        assertThat(first.path("data").path(4999).path("stationId").asString()).isEqualTo(id(5000));

        stations(5001);
        String cursor = body(mvc.perform(get(VERSIONS).with(rental())))
                .path("page")
                .path("nextCursor")
                .asString();
        assertThat(cursor).isNotBlank();
        mvc.perform(get(VERSIONS).param("cursor", cursor).with(rental()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(1))
                .andExpect(jsonPath("$.data[0].stationId").value(id(5001)))
                .andExpect(jsonPath("$.data[0].stationVersion").value(2))
                .andExpect(jsonPath("$.page.size").value(5000))
                .andExpect(jsonPath("$.page.nextCursor").hasJsonPath())
                .andExpect(jsonPath("$.page.nextCursor").doesNotExist());
    }

    @Test
    @DisplayName("F-STN-11 API-STN-15 잘못된 커서와 다른 API·지역에서 발급된 커서는 거절한다")
    void rejectsInvalidCursor() throws Exception {
        for (String cursor : List.of(
                "",
                "not-a-cursor",
                cursors.encode(id(1), "API-STN-04", "001", "ALL", 20),
                cursors.encode(OTHER, "API-STN-15", "002", 5000),
                cursors.encode(OTHER, "API-STN-15", "001", 5000))) {
            mvc.perform(get(VERSIONS).param("cursor", cursor).with(rental()))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
        }
    }

    @Test
    @DisplayName("F-STN-11 E1 원본 SQL 조회가 실패하면 빈 목록으로 처리하지 않는다")
    void reportsQueryFailure() {
        transaction.executeWithoutResult(tx -> {
            tx.setRollbackOnly();
            jdbc.sql("SET LOCAL search_path TO pg_catalog").update();
            assertThatThrownBy(() -> versions.execute(null))
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(StationErrorCode.STN_SNAPSHOT_UNAVAILABLE));
        });
    }

    @Test
    @DisplayName("F-STN-11 E2 API-STN-16 번호순으로 중복·누락·타 지역을 빼고 현재 버전의 이름·시각과 비콘 전체를 준다")
    void snapshotsAreConsistent() throws Exception {
        stations(2);
        historyAndBeacons();
        JsonNode result = body(query(List.of(id(2), OTHER, id(1), id(2), id(3))));
        assertThat(result.path("page").path("size").asInt()).isEqualTo(500);
        assertThat(result.path("page").path("nextCursor").isNull()).isTrue();
        assertThat(result.path("data").size()).isEqualTo(2);
        JsonNode first = result.path("data").path(0);
        assertThat(first.path("stationId").asString()).isEqualTo(id(1));
        assertThat(first.path("tenantId").asString()).isEqualTo("001");
        assertThat(first.path("stationVersion").asLong()).isEqualTo(2);
        assertThat(first.path("stationName").asString()).isEqualTo("역".repeat(101));
        assertThat(first.path("changedAt").asString()).isEqualTo("2026-12-19T12:30:45.123456+09:00");
        assertThat(first.path("districtCode").asString()).isEqualTo("11110");
        assertThat(first.path("adminDongCode").asString()).isEqualTo("1111051500");
        assertThat(first.path("latitude").asDouble()).isEqualTo(37.5665);
        assertThat(first.path("longitude").asDouble()).isEqualTo(126.978);
        assertThat(first.path("rackCount").asInt()).isEqualTo(12);
        assertThat(first.path("status").asString()).isEqualTo("CLOSED");
        assertThat(first.path("beaconIds")).isEqualTo(json.readTree("[\"001-B016\",\"001-B017\"]"));
        assertThat(first.size()).isEqualTo(12);
        assertThat(result.path("data").path(1).path("stationId").asString()).isEqualTo(id(2));
        assertThat(result.path("data").path(1).path("beaconIds")).isEqualTo(json.readTree("[]"));
        assertThat(body(query(List.of(OTHER))).path("data")).isEqualTo(json.readTree("[]"));
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event")
                        .query(Long.class)
                        .single())
                .isZero();
        assertThat(jdbc.sql("SELECT COUNT(*) FROM idempotency_key")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-STN-11 API-STN-17 폐쇄 지점이라도 현재 설치 번호가 일치하면 API-STN-16과 같은 상세를 반환한다")
    void installedBeaconReturnsSameSnapshot() throws Exception {
        stations(1);
        historyAndBeacons();
        JsonNode byBeacon =
                body(mvc.perform(get(BEACON).queryParam("beaconId", INSTALLED).with(rental())));
        assertThat(byBeacon.path("page").path("size").asInt()).isOne();
        assertThat(byBeacon.path("page").path("nextCursor").isNull()).isTrue();
        assertThat(byBeacon.path("data")).isEqualTo(body(query(List.of(id(1)))).path("data"));
        assertThat(byBeacon.path("data").size()).isOne();
    }

    @Test
    @DisplayName("F-STN-11 API-STN-17 쿼리에 인코딩된 슬래시와 더하기·쉼표가 있는 비콘 번호로 설치 지점을 찾는다")
    void looksUpBeaconWithReservedQueryCharacters() throws Exception {
        stations(1);
        historyAndBeacons();
        String beacon = "001-B/017+,QR";
        jdbc.sql("INSERT INTO beacon(beacon_id, station_id, installed_at) VALUES (:beacon, :station, now())")
                .param("beacon", beacon)
                .param("station", id(1))
                .update();
        JsonNode found = body(mvc.perform(get(java.net.URI.create(BEACON + "?beaconId=001-B%2F017%2B%2CQR"))
                .with(rental())));
        assertThat(found.path("data").size()).isOne();
        assertThat(found.path("data").get(0).path("stationId").asString()).isEqualTo(id(1));
        assertThat(found.path("data").get(0).path("beaconIds").values())
                .anyMatch(value -> beacon.equals(value.asString()));
    }

    @Test
    @DisplayName("F-STN-11 API-STN-17 비콘 번호 누락이나 여러 번호를 보낸 요청을 거절한다")
    void rejectsMissingOrRepeatedBeaconNumber() throws Exception {
        mvc.perform(get(BEACON).with(rental()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
        mvc.perform(get(BEACON).queryParam("beaconId", INSTALLED, "001-B016").with(rental()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
    }

    @Test
    @DisplayName("F-STN-11 E2 API-STN-17 다른 지역·미등록·미설치·철거는 현재 지점을 반환하지 않는다")
    void noInstallation() throws Exception {
        stations(1);
        historyAndBeacons();
        for (String beacon : List.of("002-B017", "001-B01", "001-B000", "001-B018")) {
            mvc.perform(get(BEACON).queryParam("beaconId", beacon).with(rental()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data").isEmpty());
        }
    }

    @Test
    @DisplayName("F-STN-11 E1 API-STN-16·17 요청 지점 중 하나라도 현재 버전 이력이 없으면 전체 조회가 실패한다")
    void missingChangeIsNotAnEmptyResult() throws Exception {
        stations(2);
        historyAndBeacons();
        jdbc.sql("DELETE FROM station_change WHERE station_id=:id AND station_version=2")
                .param("id", id(1))
                .update();
        query(List.of(id(1), id(2)))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_SNAPSHOT_UNAVAILABLE"))
                .andExpect(jsonPath("$.data").doesNotExist());
        mvc.perform(get(BEACON).queryParam("beaconId", INSTALLED).with(rental()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("STN_SNAPSHOT_UNAVAILABLE"));
    }

    @Test
    @DisplayName("F-STN-11 E3 API-STN-16 500건을 모두 반환하고 같은 번호라도 501건이면 전체 거절한다")
    void enforcesRawLimit() throws Exception {
        stations(500);
        historyAndBeacons();
        var ids = IntStream.rangeClosed(1, 500)
                .mapToObj(InternalStationSnapshotIntegrationTest::id)
                .toList();
        query(ids)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(500))
                .andExpect(jsonPath("$.data[499].stationId").value(id(500)));
        query(Collections.nCopies(501, id(1)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_SNAPSHOT_LIMIT"))
                .andExpect(jsonPath("$.data").doesNotExist());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"stationIds\":[]}",
                "{\"stationIds\":[null]}",
                "{\"stationIds\":[1]}",
                "{\"stationIds\":[\"invalid\"]}",
                "{\"stationIds\":[\"000-0193d4e7-1da0-7fa4-a501-000000000001\"]}"
            })
    @DisplayName("F-STN-11 API-STN-16 필수 번호가 없거나 번호 형식이 잘못되면 거절한다")
    void invalidStationIds(String body) throws Exception {
        mvc.perform(post(SNAPSHOTS)
                        .with(rental())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"B017", "001-", "000-B017", "001-B 017", "001-1234567890123456789012345678901234567"})
    @DisplayName("F-STN-11 API-STN-17 지역·공백·장치 번호 길이를 확인한다")
    void invalidBeacon(String beacon) throws Exception {
        mvc.perform(get(BEACON).queryParam("beaconId", beacon).with(rental()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("STN_INVALID_INPUT"));
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"RENTAL_REGIONAL", "FIELD_OPS", "PREDICTION", "SIMULATOR"})
    @DisplayName("F-STN-11 관할 대조 서비스는 번호와 상세를 조회하고 지역 Rental만 비콘을 조회한다")
    void checksAllowedCallers(ServiceModule module) throws Exception {
        var caller = module.isRegional()
                ? fromService(module, SEOUL)
                : fromService(module).tenant(SEOUL);
        mvc.perform(get(VERSIONS).with(caller)).andExpect(status().isOk());
        mvc.perform(post(SNAPSHOTS)
                        .with(caller)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("stationIds", List.of(id(1))))))
                .andExpect(status().isOk());
        if (module != RENTAL_REGIONAL) {
            mvc.perform(get(BEACON).queryParam("beaconId", INSTALLED).with(caller))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        }
    }

    @Test
    @DisplayName("F-STN-11 지자체 불일치와 허용되지 않은 배포·인증 누락은 조회 전에 차단한다")
    void rejectsForeignRegionAndUnknownCallers() throws Exception {
        mvc.perform(get(VERSIONS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("STN_INTERNAL_AUTH_REQUIRED"));
        mvc.perform(get(VERSIONS).with(fromService(RENTAL_REGIONAL, DAEJEON)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
        for (var forbidden : List.of(
                fromService(RENTAL_CENTRAL).tenant(SEOUL),
                fromService(BIKE, SEOUL),
                TrustedRequests.fromGateway().tenant(SEOUL))) {
            mvc.perform(get(VERSIONS).with(forbidden))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("STN_FORBIDDEN"));
            mvc.perform(post(SNAPSHOTS)
                            .with(forbidden)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{}"))
                    .andExpect(status().isForbidden());
            mvc.perform(get(BEACON).queryParam("beaconId", INSTALLED).with(forbidden))
                    .andExpect(status().isForbidden());
        }
    }

    private void stations(int count) {
        jdbc.sql("""
                INSERT INTO station(station_id, station_name, address, latitude, longitude, district_code,
                            admin_dong_code, rack_count, status, station_version)
                SELECT :prefix || lpad(i::text, 12, '0'), repeat('역', 101), '가람로 10', 37.5665, 126.978,
                       '11110', '1111051500', 12, CASE WHEN i=1 THEN 'CLOSED' ELSE 'WAIT_INSTALL' END, 2
                  FROM generate_series(1, :count) as i ON CONFLICT DO NOTHING
                """).param("prefix", PREFIX).param("count", count).update();
    }

    private void historyAndBeacons() {
        jdbc.sql("""
                INSERT INTO station_change(station_id,station_version,status,changed_fields,actor_type,actor_ref,reason,changed_at)
                SELECT station_id, n, status, '{"change":true}', 'IMPORT', 'batch', '대조 시험',
                       CASE WHEN n=1 THEN TIMESTAMPTZ '2026-12-18 00:00:00Z' ELSE TIMESTAMPTZ '2026-12-19 03:30:45.123456Z' END
                  FROM station CROSS JOIN generate_series(1,2) AS n
                """).update();
        jdbc.sql("""
                INSERT INTO beacon(beacon_id, station_id, installed_at, removed_at) VALUES
                ('001-B017', :id, now(), NULL), ('001-B016', :id, now(), NULL),
                ('001-B018', :id, now(), now()), ('001-B000', NULL, NULL, NULL)
                """).param("id", id(1)).update();
    }

    private ResultActions query(List<String> ids) throws Exception {
        return mvc.perform(post(SNAPSHOTS)
                .with(rental())
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("stationIds", ids))));
    }

    private JsonNode body(ResultActions result) throws Exception {
        var response = result.andExpect(status().isOk()).andReturn().getResponse();
        return json.readTree(response.getContentAsByteArray());
    }

    private static TrustedRequests rental() {
        return fromService(RENTAL_REGIONAL, SEOUL);
    }

    private static String id(int value) {
        return PREFIX + "%012d".formatted(value);
    }
}
