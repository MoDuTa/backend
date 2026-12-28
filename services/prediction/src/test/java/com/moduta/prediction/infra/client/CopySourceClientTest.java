package com.moduta.prediction.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.prediction.application.port.StationPort;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.application.port.VersionPage;
import com.moduta.prediction.domain.copy.StationSnapshot;
import com.moduta.prediction.domain.copy.TenantStatusUpdate;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClientException;

/** 응답은 상대 API 명세서의 예시를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class CopySourceClientTest {

    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String VERSIONS = "/internal/station/station-versions";
    private static final String SNAPSHOTS = "/internal/station/snapshot-queries";
    private static final String TENANT_STATUS = "/internal/tenant/tenants/001/status";
    private static final String STATION_ROW = """
            {"tenantId":"001","stationId":"%s","stationVersion":7,"stationName":"가람역",
             "changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110","adminDongCode":"1111051500",
             "latitude":37.5665,"longitude":126.978,"rackCount":12,"status":"OPERATING",
             "beaconIds":["001-B017"]}""".formatted(STATION);
    private static final String TENANT_ROW = """
            {"data":{"tenantId":"001","operationStatus":"ACTIVE",
              "flags":{"isRentalAllowed":true,"isPassPurchaseAllowed":true},
              "appliedNo":3,"appliedAt":"2026-12-01T00:00:00+09:00","latestChangeNo":4,
              "reservation":{"reservationNo":4,"targetStatus":"ENDED","effectiveAt":"2026-12-31T00:00:00+09:00",
                "flags":{"isRentalAllowed":false,"isPassPurchaseAllowed":false}},
              "cleanupCompletedAt":null}}""";

    @RegisterExtension
    static final WireMockExtension SOURCE = WireMockExtension.newInstance().build();

    @Autowired
    StationPort stations;

    @Autowired
    TenantPort tenants;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.station.region-001", SOURCE::getPort);
        registry.add("moduta.local.ports.tenant.central", SOURCE::getPort);
    }

    @Test
    @DisplayName("API-STN-15 버전 목록을 쪽마다 커서를 넘겨 읽는다")
    void listsVersions() {
        SOURCE.stubFor(
                get(urlPathEqualTo(VERSIONS)).withQueryParam("cursor", absent()).willReturn(okJson("""
                        {"data":[{"stationId":"001-S1","stationVersion":7}],"page":{"nextCursor":"NEXT","size":5000}}""")));
        SOURCE.stubFor(get(urlPathEqualTo(VERSIONS))
                .withQueryParam("cursor", equalTo("NEXT"))
                .willReturn(okJson("""
                        {"data":[{"stationId":"001-S2","stationVersion":1}],"page":{"nextCursor":null,"size":5000}}""")));

        assertThat(stations.listVersions(null)).isEqualTo(new VersionPage(Map.of("001-S1", 7L), "NEXT", 0));
        assertThat(stations.listVersions("NEXT")).isEqualTo(new VersionPage(Map.of("001-S2", 1L), null, 0));
        SOURCE.verify(getRequestedFor(urlPathEqualTo(VERSIONS))
                .withQueryParam("cursor", absent())
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Internal-Service", equalTo("prediction")));
    }

    @Test
    @DisplayName("API-STN-16 대여소의 이름, 변경 적용 시각, 거치대 수까지 읽는다")
    void readsStation() {
        SOURCE.stubFor(post(urlPathEqualTo(SNAPSHOTS))
                .withRequestBody(equalToJson("{\"stationIds\":[\"" + STATION + "\"]}"))
                .willReturn(okJson(rows(STATION_ROW))));

        assertThat(stations.getSnapshots(List.of(STATION)))
                .containsExactly(new StationSnapshot(
                        STATION,
                        7,
                        "가람역",
                        OffsetDateTime.parse("2026-12-18T01:00:00Z"),
                        new BigDecimal("37.5665"),
                        new BigDecimal("126.978"),
                        12,
                        "OPERATING"));
    }

    @Test
    @DisplayName("API-TNT-29 현재 상태와 예정, 두 번호를 읽는다. 예약 번호는 보내지 않는다")
    void readsTenant() {
        SOURCE.stubFor(get(urlPathEqualTo(TENANT_STATUS)).willReturn(okJson(TENANT_ROW)));

        assertThat(tenants.getStatus())
                .isEqualTo(TenantStatusUpdate.fromSource(
                        4L,
                        TenantStatusUpdate.applied(3L, "ACTIVE", OffsetDateTime.parse("2026-12-01T00:00:00+09:00")),
                        TenantStatusUpdate.reservation(
                                4L, "ENDED", OffsetDateTime.parse("2026-12-31T00:00:00+09:00"))));
        SOURCE.verify(getRequestedFor(urlPathEqualTo(TENANT_STATUS)).withQueryParam("reservationNo", absent()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"       | "tenantId":"002"
                    "stationId":"001-      | "stationId":"002-
                    "stationVersion":7     | "stationVersion":0
                    "stationName":"가람역"  | "stationName":null
                    "stationName":"가람역"  | "stationName":""
                    "changedAt":"2026-12-18T10:00:00+09:00" | "changedAt":null
                    "latitude":37.5665     | "latitude":97
                    "longitude":126.978    | "longitude":null
                    "rackCount":12         | "rackCount":0
                    "OPERATING"            | "OPEN"
                    """)
    @DisplayName("F-PRD-07 E2 다른 지자체의 대여소나 계약과 다른 값은 그 줄만 빼고 나머지를 읽는다")
    void skipsWrongStation(String from, String to) {
        SOURCE.stubFor(post(urlPathEqualTo(SNAPSHOTS))
                .willReturn(
                        okJson(rows(STATION_ROW.replace(from, to), "null", STATION_ROW.replace(STATION, "001-S2")))));

        assertThat(stations.getSnapshots(List.of(STATION, "001-S2")))
                .extracting(StationSnapshot::stationId)
                .containsExactly("001-S2");
    }

    @Test
    @DisplayName("F-PRD-07 E2 버전 목록에서도 계약과 다른 줄만 빼고 뺀 수를 알린다")
    void skipsWrongVersion() {
        SOURCE.stubFor(get(urlPathEqualTo(VERSIONS)).willReturn(okJson("""
                {"data":[{"stationId":"001-S1","stationVersion":null},{"stationId":"002-S1","stationVersion":1},
                         {"stationId":"001-S2","stationVersion":4}],
                 "page":{"nextCursor":null,"size":5000}}""")));

        assertThat(stations.listVersions(null)).isEqualTo(new VersionPage(Map.of("001-S2", 4L), null, 2));
    }

    @Test
    @DisplayName("F-PRD-07 E1 원본이 실패로 답하거나 다른 지자체의 상태를 주면 실패로 알린다")
    void failsWithoutAnswer() {
        SOURCE.stubFor(get(urlPathEqualTo(VERSIONS)).willReturn(serverError()));
        SOURCE.stubFor(get(urlPathEqualTo(TENANT_STATUS))
                .willReturn(okJson(TENANT_ROW.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""))));

        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> stations.listVersions(null));
        assertThatIllegalArgumentException().isThrownBy(() -> tenants.getStatus());
    }

    @Test
    @DisplayName("F-PRD-07 E1 값의 형식이 달라 응답 전체를 읽을 수 없으면 실패로 알린다")
    void failsWithUnreadableAnswer() {
        SOURCE.stubFor(post(urlPathEqualTo(SNAPSHOTS))
                .willReturn(okJson(rows(STATION_ROW.replace("\"rackCount\":12", "\"rackCount\":\"많음\"")))));

        assertThatExceptionOfType(RestClientException.class).isThrownBy(() -> stations.getSnapshots(List.of(STATION)));
    }

    private static String rows(String... rows) {
        return "{\"data\":[" + String.join(",", rows) + "],\"page\":{\"nextCursor\":null,\"size\":500}}";
    }
}
