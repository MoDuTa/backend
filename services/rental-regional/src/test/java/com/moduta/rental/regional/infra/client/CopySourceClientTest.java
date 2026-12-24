package com.moduta.rental.regional.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.port.BikePort;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.SnapshotBatch;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.application.port.VersionPage;
import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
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

/** 응답은 상대 API 명세서의 예시에서 쓰는 필드를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class CopySourceClientTest {

    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String KEY = "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=";
    private static final String OLD_KEY = "PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=";
    private static final String TENANT_STATUS = "/internal/tenant/tenants/001/status";

    @RegisterExtension
    static final WireMockExtension SOURCE = WireMockExtension.newInstance().build();

    @Autowired
    BikePort bikes;

    @Autowired
    StationPort stations;

    @Autowired
    PolicyPort policies;

    @Autowired
    TenantPort tenants;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.bike.region-001", SOURCE::getPort);
        registry.add("moduta.local.ports.station.region-001", SOURCE::getPort);
        registry.add("moduta.local.ports.policy.central", SOURCE::getPort);
        registry.add("moduta.local.ports.tenant.central", SOURCE::getPort);
    }

    @Test
    @DisplayName("API-BIK-16 버전 목록을 쪽마다 커서를 넘겨 읽는다")
    void listsBikeVersions() {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", absent())
                .willReturn(okJson("""
                        {"data":[{"bikeNo":"001-000123","bikeVersion":4}],"page":{"nextCursor":"001-000123","size":1}}""")));
        SOURCE.stubFor(get(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", equalTo("001-000123"))
                .willReturn(okJson("""
                        {"data":[],"page":{"nextCursor":null,"size":1}}""")));

        var first = bikes.listVersions(null);
        var second = bikes.listVersions(first.nextCursor());

        assertThat(first.versions()).isEqualTo(Map.of("001-000123", 4L));
        assertThat(second.versions()).isEmpty();
        assertThat(second.nextCursor()).isNull();
        SOURCE.verify(getRequestedFor(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", absent())
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Internal-Service", equalTo("rental")));
    }

    @Test
    @DisplayName("API-BIK-17 자전거 번호를 쉼표로 이어 보내고 두 공개키와 사유별 반영 순번을 받는다")
    void readsBikes() {
        stubBikes("""
                {"bikeNo":"001-000123","tenantId":"001","bikeVersion":4,"operationStatus":"INSPECTION",
                 "currentPublicKey":"%s","previousPublicKey":"%s",
                 "previousKeyExpiresAt":"2026-12-19T14:00:00+09:00",
                 "reasons":[{"reasonType":"BREAKDOWN_REPORT","basisId":null,"appliedSeq":3,"active":true}]}""".formatted(KEY, OLD_KEY));

        assertThat(bikes.getSnapshots(List.of("001-000123", "001-000124")).snapshots())
                .containsExactly(BikeSnapshot.of(
                        "001",
                        "001-000123",
                        4L,
                        "INSPECTION",
                        KEY,
                        OLD_KEY,
                        OffsetDateTime.parse("2026-12-19T05:00:00Z"),
                        List.of(BikeSnapshot.Reason.of("BREAKDOWN_REPORT", null, 3L, true))));
        SOURCE.verify(getRequestedFor(urlPathEqualTo("/internal/bike/bikes/snapshots"))
                .withQueryParam("bikeNos", equalTo("001-000123,001-000124")));
    }

    @Test
    @DisplayName("API-STN-15·16·17 대여소의 버전, 지금 값, 비콘이 설치된 대여소를 읽는다")
    void readsStations() {
        String row = """
                {"data":[{"tenantId":"001","stationId":"%s","stationVersion":7,"stationName":"가람역",
                          "changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110","adminDongCode":"1111051500",
                          "latitude":37.5665,"longitude":126.978,"rackCount":12,"status":"OPERATING",
                          "beaconIds":["001-B017"]}],
                 "page":{"nextCursor":null,"size":500}}""".formatted(STATION);
        SOURCE.stubFor(
                get(urlPathEqualTo("/internal/station/station-versions")).willReturn(okJson("""
                {"data":[{"stationId":"%s","stationVersion":7}],"page":{"nextCursor":null,"size":5000}}""".formatted(STATION))));
        SOURCE.stubFor(post(urlPathEqualTo("/internal/station/snapshot-queries"))
                .withRequestBody(equalToJson("{\"stationIds\":[\"" + STATION + "\"]}"))
                .willReturn(okJson(row)));
        SOURCE.stubFor(get(urlPathEqualTo("/internal/station/beacons/stations"))
                .withQueryParam("beaconId", equalTo("001-B017"))
                .willReturn(okJson(row)));
        StationSnapshot expected =
                StationSnapshot.of("001", STATION, 7L, 37.5665, 126.978, "OPERATING", List.of("001-B017"));

        assertThat(stations.listVersions(null).versions()).isEqualTo(Map.of(STATION, 7L));
        assertThat(stations.getSnapshots(List.of(STATION)).snapshots()).containsExactly(expected);
        assertThat(stations.findByBeacon("001-B017")).containsExactly(expected);
    }

    @Test
    @DisplayName("API-POL-18·19 자기 지자체의 마지막 순서와 시행 중·예정 버전을 읽는다")
    void readsPolicy() {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/policy/change-orders"))
                .withQueryParam("tenantId", equalTo("001"))
                .willReturn(okJson("{\"data\":[{\"tenantId\":\"001\",\"lastChangeNo\":7}]}")));
        SOURCE.stubFor(get(urlPathEqualTo("/internal/policy/tenants/001/policy-snapshot"))
                .willReturn(okJson("""
                        {"data":{"tenantId":"001","lastChangeNo":7,"readAt":"2026-12-24T09:00:00+09:00",
                          "currentVersion":{"versionId":"P1","changeNo":5,"effectiveAt":"2026-12-01T00:00:00+09:00",
                            "chargeUnitMinutes":5,"unitFee":200,"graceMinutes":5,"feeCap":null,"theftHours":4,
                            "lossHours":24},
                          "plannedVersions":[]}}""")));

        assertThat(policies.getLastChangeNo()).isEqualTo(7);
        assertThat(policies.getSnapshot())
                .isEqualTo(new PolicySnapshot(
                        7,
                        PolicyVersion.of(
                                "P1", 5L, OffsetDateTime.parse("2026-11-30T15:00:00Z"), 5, 200, 5, null, 4, 24),
                        List.of()));
    }

    @Test
    @DisplayName("API-POL-18 정책 이력이 아직 없는 지자체는 순서 0으로 본다. 다른 실패는 그대로 알린다")
    void readsMissingPolicy() {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/policy/change-orders"))
                .willReturn(jsonResponse("{\"code\":\"POL_TENANT_NOT_FOUND\",\"message\":\"없음\"}", 404)));
        assertThat(policies.getLastChangeNo()).isZero();

        SOURCE.stubFor(get(urlPathEqualTo("/internal/policy/change-orders")).willReturn(serverError()));
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(policies::getLastChangeNo);
    }

    @Test
    @DisplayName("API-TNT-29 현재 상태와 예정을 읽고, 예약 번호는 확인할 때만 보낸다")
    void readsTenant() {
        SOURCE.stubFor(get(urlPathEqualTo(TENANT_STATUS)).willReturn(okJson("""
                {"data":{"tenantId":"001","operationStatus":"ACTIVE",
                  "flags":{"isRentalAllowed":true,"isPassPurchaseAllowed":true},
                  "appliedNo":3,"appliedAt":"2026-12-01T00:00:00+09:00","latestChangeNo":4,
                  "reservation":{"reservationNo":4,"targetStatus":"PAUSED",
                    "effectiveAt":"2026-12-24T09:00:00+09:00",
                    "flags":{"isRentalAllowed":false,"isPassPurchaseAllowed":false}},
                  "cleanupCompletedAt":null}}""")));

        TenantStatusUpdate status = tenants.getStatus(4L);
        tenants.getStatus(null);

        assertThat(status)
                .isEqualTo(TenantStatusUpdate.fromSource(
                        4L,
                        TenantStatusUpdate.applied(
                                3L, "ACTIVE", OffsetDateTime.parse("2026-12-01T00:00:00+09:00"), true),
                        TenantStatusUpdate.reservation(
                                4L, "PAUSED", OffsetDateTime.parse("2026-12-24T09:00:00+09:00"), false),
                        null));
        SOURCE.verify(1, getRequestedFor(urlPathEqualTo(TENANT_STATUS)).withQueryParam("reservationNo", equalTo("4")));
        SOURCE.verify(1, getRequestedFor(urlPathEqualTo(TENANT_STATUS)).withQueryParam("reservationNo", absent()));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"                | "tenantId":"002"
                    "bikeNo":"001-000123"           | "bikeNo":null
                    "bikeVersion":4                 | "bikeVersion":0
                    "ACTIVE"                        | "BROKEN"
                    "currentPublicKey":null         | "currentPublicKey":"1"
                    "reasons":[]                    | "reasons":[null]
                    """)
    @DisplayName("F-RNT-26 E3 다른 지자체의 자전거나 계약과 다른 값은 그 줄만 빼고 나머지를 읽는다")
    void skipsWrongBike(String from, String to) {
        String row = """
                {"bikeNo":"001-000123","tenantId":"001","bikeVersion":4,"operationStatus":"ACTIVE",
                 "currentPublicKey":null,"previousPublicKey":null,"previousKeyExpiresAt":null,"reasons":[]}""";
        stubBikes(String.join(",", row.replace(from, to), "null", row.replace("000123", "000124")));

        SnapshotBatch<BikeSnapshot> batch = bikes.getSnapshots(List.of("001-000123", "001-000124"));

        assertThat(batch.snapshots()).extracting(BikeSnapshot::bikeNo).containsExactly("001-000124");
        assertThat(batch.rejectedCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-RNT-26 E3 버전 목록과 대여소의 상세도 계약과 다른 줄만 뺀다")
    void skipsWrongRows() {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/bike/bikes/versions")).willReturn(okJson("""
                {"data":[{"bikeNo":"002-000001","bikeVersion":1},{"bikeNo":"001-000123","bikeVersion":4}],
                 "page":{"nextCursor":null,"size":5000}}""")));
        SOURCE.stubFor(get(urlPathEqualTo("/internal/station/station-versions")).willReturn(okJson("""
                {"data":[{"stationId":"001-S1","stationVersion":null},{"stationId":"001-S2","stationVersion":4}],
                 "page":{"nextCursor":null,"size":5000}}""")));
        SOURCE.stubFor(
                post(urlPathEqualTo("/internal/station/snapshot-queries")).willReturn(okJson("""
                {"data":[{"tenantId":"001","stationId":"001-S1","stationVersion":1,"latitude":97,"longitude":126.978,
                          "status":"OPERATING","beaconIds":[]},
                         {"tenantId":"001","stationId":"001-S2","stationVersion":4,"latitude":37.5665,
                          "longitude":126.978,"status":"OPERATING","beaconIds":[]}],
                 "page":{"nextCursor":null,"size":500}}""")));

        assertThat(bikes.listVersions(null)).isEqualTo(new VersionPage(Map.of("001-000123", 4L), null, 1));
        assertThat(stations.listVersions(null)).isEqualTo(new VersionPage(Map.of("001-S2", 4L), null, 1));
        SnapshotBatch<StationSnapshot> batch = stations.getSnapshots(List.of("001-S1", "001-S2"));
        assertThat(batch.snapshots()).extracting(StationSnapshot::stationId).containsExactly("001-S2");
        assertThat(batch.rejectedCount()).isOne();
    }

    @Test
    @DisplayName("F-RNT-26 E2 원본이 실패로 답하면 실패로 알린다")
    void failsWithoutAnswer() {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/station/station-versions")).willReturn(serverError()));

        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> stations.listVersions(null));
    }

    private static void stubBikes(String rows) {
        SOURCE.stubFor(get(urlPathEqualTo("/internal/bike/bikes/snapshots"))
                .willReturn(okJson("{\"data\":[" + rows + "],\"page\":{\"nextCursor\":null,\"size\":200}}")));
    }
}
