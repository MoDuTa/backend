package com.moduta.prediction.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.serverError;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.prediction.application.port.StationNumberPort;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** API-ITG-11 대여소 공개 자료 번호. 응답은 integration API 명세서의 예시를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class IntegrationClientTest {

    private static final String PATH = "/internal/integration/station-numbers";

    @RegisterExtension
    static final WireMockExtension INTEGRATION = WireMockExtension.newInstance().build();

    @Autowired
    StationNumberPort stationNumbers;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.integration.region-001", INTEGRATION::getPort);
    }

    @Test
    @DisplayName("API-ITG-11 번호가 확인된 대여소만 읽고, 빈 목록은 정상으로 읽는다")
    void readsNumbers() {
        INTEGRATION.stubFor(get(PATH).willReturn(okJson("""
                {"data":{"stations":[
                  {"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","stationNo":"102",
                   "sourceSystemId":"SEOUL_SAMPLE","sourceStationId":"ST-4"},
                  {"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632002","stationNo":null,
                   "sourceSystemId":"SEOUL_SAMPLE","sourceStationId":"ST-8"}]}}""")));
        assertThat(stationNumbers.getNumbers()).isEqualTo(Map.of("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", "102"));
        INTEGRATION.verify(getRequestedFor(urlEqualTo(PATH))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Internal-Service", equalTo("prediction")));

        INTEGRATION.stubFor(get(PATH).willReturn(okJson("{\"data\":{\"stations\":[]}}")));
        assertThat(stationNumbers.getNumbers()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"data\":null}",
                "{\"data\":{}}",
                "{\"data\":{\"stations\":null}}",
                "{\"data\":{\"stations\":[null]}}",
                "{\"data\":{\"stations\":[{\"stationId\":\"001-S1\"}]}}",
                "{\"data\":{\"stations\":[{\"stationNo\":\"1\"}]}}",
                "{\"data\":{\"stations\":[{\"stationId\":null,\"stationNo\":\"1\"}]}}",
                "{\"data\":{\"stations\":[{\"stationId\":\"001-S1\",\"stationNo\":\"1\"},"
                        + "{\"stationId\":\"002-S2\",\"stationNo\":\"2\"}]}}",
                "{\"data\":{\"stations\":[{\"stationId\":\"001-S1\",\"stationNo\":\"1\"},"
                        + "{\"stationId\":\"001-S1\",\"stationNo\":null}]}}",
            })
    @DisplayName("F-PRD-08 E3 다른 지역의 번호, 같은 대여소 두 번, 빠진 항목이 하나라도 있으면 전체를 쓰지 않는다")
    void rejectsBrokenAnswer(String body) {
        INTEGRATION.stubFor(get(PATH).willReturn(okJson(body)));
        assertThatThrownBy(stationNumbers::getNumbers).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("F-PRD-08 E3 integration이 오류로 답하면 예외로 알린다")
    void failsOnError() {
        INTEGRATION.stubFor(get(PATH).willReturn(serverError()));
        assertThatThrownBy(stationNumbers::getNumbers).isInstanceOf(RuntimeException.class);
    }
}
