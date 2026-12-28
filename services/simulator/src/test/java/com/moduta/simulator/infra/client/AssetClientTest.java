package com.moduta.simulator.infra.client;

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
import com.moduta.simulator.application.port.BikePort;
import com.moduta.simulator.application.port.StationPort;
import com.moduta.simulator.domain.copy.BikeSnapshot;
import com.moduta.simulator.domain.copy.StationSnapshot;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 상대 API 명세서의 예시에서 쓰는 필드를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class AssetClientTest {

    private static final String STATION = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";

    @RegisterExtension
    static final WireMockExtension REGION_1 = WireMockExtension.newInstance().build();

    @Autowired
    BikePort bikes;

    @Autowired
    StationPort stations;

    @DynamicPropertySource
    static void regionPorts(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.bike.region-001", REGION_1::getPort);
        registry.add("moduta.local.ports.station.region-001", REGION_1::getPort);
        registry.add("moduta.local.ports.gateway.central", REGION_1::getPort);
    }

    @Test
    @DisplayName("API-BIK-16 버전 목록을 쪽마다 커서를 넘겨 읽는다")
    void listsBikeVersions() {
        REGION_1.stubFor(get(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", absent())
                .willReturn(okJson("""
                        {"data":[{"bikeNo":"001-000123","bikeVersion":4}],"page":{"nextCursor":"001-000123","size":1}}""")));
        REGION_1.stubFor(get(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", equalTo("001-000123"))
                .willReturn(okJson("""
                        {"data":[],"page":{"nextCursor":null,"size":1}}""")));

        var first = bikes.listVersions("001", null);
        var second = bikes.listVersions("001", first.nextCursor());

        assertThat(first.versions()).isEqualTo(Map.of("001-000123", 4L));
        assertThat(second.versions()).isEmpty();
        assertThat(second.nextCursor()).isNull();
        REGION_1.verify(getRequestedFor(urlPathEqualTo("/internal/bike/bikes/versions"))
                .withQueryParam("cursor", absent())
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Internal-Service", equalTo("simulator")));
    }

    @Test
    @DisplayName("API-BIK-17 자전거 번호를 쉼표로 이어 보내고 현재 공개키만 쓴다")
    void readsBikes() {
        stubBikes("""
                {"bikeNo":"001-000123","tenantId":"001","bikeVersion":4,"operationStatus":"INSPECTION",
                 "currentPublicKey":"11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=","previousPublicKey":null,
                 "previousKeyExpiresAt":null,"reasons":[]},
                {"bikeNo":"001-000124","tenantId":"001","bikeVersion":2,"operationStatus":"BLOCKED",
                 "currentPublicKey":null,"previousPublicKey":null,"previousKeyExpiresAt":null,"reasons":[]}""");

        List<BikeSnapshot> snapshots = bikes.getSnapshots("001", List.of("001-000123", "001-000124"));

        assertThat(snapshots)
                .containsExactly(
                        BikeSnapshot.of("001-000123", "001", "11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=", 4),
                        BikeSnapshot.of("001-000124", "001", null, 2));
        REGION_1.verify(getRequestedFor(urlPathEqualTo("/internal/bike/bikes/snapshots"))
                .withQueryParam("bikeNos", equalTo("001-000123,001-000124")));
    }

    @Test
    @DisplayName("API-STN-15·16 대여소 버전과 지금 값을 읽는다")
    void readsStations() {
        REGION_1.stubFor(
                get(urlPathEqualTo("/internal/station/station-versions")).willReturn(okJson("""
                {"data":[{"stationId":"%s","stationVersion":7}],"page":{"nextCursor":null,"size":5000}}""".formatted(STATION))));
        REGION_1.stubFor(post(urlPathEqualTo("/internal/station/snapshot-queries"))
                .withRequestBody(equalToJson("{\"stationIds\":[\"" + STATION + "\"]}"))
                .willReturn(okJson("""
                        {"data":[{"tenantId":"001","stationId":"%s","stationVersion":7,"stationName":"가람역",
                                  "changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110",
                                  "adminDongCode":"1111051500","latitude":37.5665,"longitude":126.978,"rackCount":12,
                                  "status":"OPERATING","beaconIds":["001-B017"]}],
                         "page":{"nextCursor":null,"size":500}}""".formatted(STATION))));

        assertThat(stations.listVersions("001", null).versions()).isEqualTo(Map.of(STATION, 7L));
        assertThat(stations.getSnapshots("001", List.of(STATION)))
                .containsExactly(
                        StationSnapshot.of(STATION, "001", 37.5665, 126.978, "OPERATING", 12, 7, List.of("001-B017")));
    }

    @Test
    @DisplayName("F-SIM-11 E4 다른 지자체의 자전거가 섞여 오거나 원본이 실패하면 반영하지 않고 실패로 알린다")
    void rejectsWrongAnswer() {
        stubBikes("""
                {"bikeNo":"002-000123","tenantId":"002","bikeVersion":4,"currentPublicKey":null}""");
        assertThatIllegalArgumentException().isThrownBy(() -> bikes.getSnapshots("001", List.of("001-000123")));

        REGION_1.stubFor(
                get(urlPathEqualTo("/internal/station/station-versions")).willReturn(serverError()));
        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> stations.listVersions("001", null));
    }

    private static void stubBikes(String rows) {
        REGION_1.stubFor(get(urlPathEqualTo("/internal/bike/bikes/snapshots"))
                .willReturn(okJson("{\"data\":[" + rows + "],\"page\":{\"nextCursor\":null,\"size\":200}}")));
    }
}
