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
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** API-FOP-40 운행 현황. 응답은 field-ops API 명세서의 예시를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class FieldOpsClientTest {

    private static final String PATH = "/internal/field-ops/operation-status";
    private static final String STATUS = """
            {"data":{"tenantId":"001","centers":[{"centerId":"0193d4e7-1da0-7fa4-a501-f4c7b1632051",
              "statusAt":"2026-12-19T14:18:00+09:00","planVersion":318,"workingTruckCount":3,
              "manualRecoveryTruckCount":1,"normalLoad":11,"brokenLoad":4,"freeCapacity":29,
              "stations":[{"stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","remainingDeployQty":4,
                "remainingCollectQty":0,"isWorking":false,"isArrivalProtected":true,
                "nextEtaAt":"2026-12-19T14:25:00+09:00"}]}]}}""";

    @RegisterExtension
    static final WireMockExtension FIELD_OPS = WireMockExtension.newInstance().build();

    @Autowired
    FieldOpsPort fieldOps;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.field-ops.region-001", FIELD_OPS::getPort);
    }

    @Test
    @DisplayName("API-FOP-40 모든 센터의 현황을 읽는다")
    void readsCenters() {
        FIELD_OPS.stubFor(get(PATH).willReturn(okJson(STATUS)));
        assertThat(fieldOps.getCenters())
                .containsExactly(new OpsCenterReport(
                        "0193d4e7-1da0-7fa4-a501-f4c7b1632051",
                        OffsetDateTime.parse("2026-12-19T05:18:00Z"),
                        318L,
                        3,
                        1,
                        11,
                        4,
                        29,
                        List.of(new OpsCenterReport.Station(
                                "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                                4,
                                0,
                                false,
                                true,
                                OffsetDateTime.parse("2026-12-19T05:25:00Z")))));
        FIELD_OPS.verify(getRequestedFor(urlEqualTo(PATH))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withHeader("X-Internal-Service", equalTo("prediction")));
    }

    @Test
    @DisplayName("F-PRD-05 2단계 값이 빠진 센터도 읽어 그 센터만 뺄 수 있게 한다")
    void readsBrokenCenter() {
        FIELD_OPS.stubFor(get(PATH).willReturn(okJson("""
                {"data":{"tenantId":"001","centers":[null,{"centerId":"C1"},{"centerId":"C2","stations":[null]}]}}""")));
        List<OpsCenterReport> centers = fieldOps.getCenters();
        assertThat(centers).hasSize(3);
        assertThat(centers.get(0)).isNull();
        assertThat(centers.get(1).statusAt()).isNull();
        assertThat(centers.get(2).stations()).containsOnlyNulls();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"data\":{\"tenantId\":\"002\",\"centers\":[]}}",
                "{\"data\":{\"tenantId\":\"001\"}}",
                "{\"data\":null}",
            })
    @DisplayName("F-PRD-05 E8 다른 지자체의 것이거나 센터 목록이 없으면 받지 못한 것이다")
    void rejectsOthers(String body) {
        FIELD_OPS.stubFor(get(PATH).willReturn(okJson(body)));
        assertThatThrownBy(fieldOps::getCenters).isInstanceOf(RuntimeException.class);
    }

    @Test
    @DisplayName("F-PRD-05 E8 field-ops가 오류로 답하면 받지 못한 것이다")
    void failsOnError() {
        FIELD_OPS.stubFor(get(PATH).willReturn(serverError()));
        assertThatThrownBy(fieldOps::getCenters).isInstanceOf(RuntimeException.class);
    }
}
