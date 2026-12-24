package com.moduta.report.infra.client.rental;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.report.application.port.RentalPort.DecisionOutcomeKind;
import com.moduta.report.application.port.RentalPort.Kind;
import com.moduta.report.application.port.RentalPort.RentalDecisionOutcome;
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.SiteResult;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.time.Instant;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.support.RestClientAdapter;
import org.springframework.web.service.invoker.HttpServiceProxyFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class RentalClientWireMockTest {

    private static WireMockServer wireMock;
    private static JsonMapper json;
    private static RentalClientAdapter adapter;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
        json = JsonMapper.builder().build();

        HttpClient httpClient =
                HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        RestClient restClient = RestClient.builder()
                .baseUrl(wireMock.baseUrl())
                .requestFactory(new JdkClientHttpRequestFactory(httpClient))
                .defaultStatusHandler(HttpStatusCode::isError, (request, response) -> {
                    String code = null;
                    try {
                        JsonNode node = json.readTree(response.getBody()).path("code");
                        code = node.isString() ? node.asString() : null;
                    } catch (JacksonException ignored) {
                        // non-JSON error body
                    }
                    throw RemoteCallException.error(
                            "rental-regional", response.getStatusCode().value(), code);
                })
                .build();

        RentalClient client = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(RentalClient.class);
        adapter = new RentalClientAdapter(client, json);
    }

    @AfterAll
    static void stopWireMock() {
        wireMock.stop();
    }

    @BeforeEach
    void resetStubs() {
        wireMock.resetAll();
    }

    @Test
    @DisplayName("API-RNT-28 잠금 해제 실패 호출의 경로·멱등 키·본문 매핑과 CONFIRMED/REJECTED 응답을 검증한다")
    void apiRnt28UnlockFailure() {
        wireMock.stubFor(post(urlEqualTo("/internal/rental/user-reports/unlock-failures"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "result": "SLOT_RELEASED",
                                    "bikeNo": "001-000123",
                                    "isTheftHold": false,
                                    "isRidingAtReport": false
                                  }
                                }
                                """)));

        RentalIntakeOutcome outcome = adapter.reportUnlockFailure(
                "rpt-28",
                "user-1",
                Instant.parse("2026-12-24T01:00:00.123456Z"),
                UnlockTarget.RENT_REQUEST,
                "001-req-1",
                null,
                "잠금이 풀리지 않습니다.",
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"));

        assertThat(outcome.kind()).isEqualTo(Kind.CONFIRMED);
        assertThat(outcome.result()).isEqualTo("SLOT_RELEASED");
        assertThat(outcome.bikeNo()).isEqualTo("001-000123");

        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/user-reports/unlock-failures"))
                .withHeader("Idempotency-Key", equalTo("rpt-28"))
                .withRequestBody(matchingJsonPath("$.reportId", equalTo("rpt-28")))
                .withRequestBody(matchingJsonPath("$.targetType", equalTo("RENT_REQUEST")))
                .withRequestBody(matchingJsonPath("$.rentRequestId", equalTo("001-req-1")))
                .withRequestBody(matchingJsonPath("$.reportedAt", equalTo("2026-12-24T10:00:00.123456+09:00"))));
    }

    @Test
    @DisplayName("API-RNT-29 반납 확인 실패 호출의 경로·세션 증거 JSON 객체 전달과 도난 보류 응답을 검증한다")
    void apiRnt29ReturnFailure() {
        wireMock.stubFor(post(urlEqualTo("/internal/rental/user-reports/return-failures"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "result": "THEFT_HOLD",
                                    "bikeNo": "001-000456",
                                    "isTheftHold": true,
                                    "isRidingAtReport": true
                                  }
                                }
                                """)));

        RentalIntakeOutcome outcome = adapter.reportReturnFailure(
                "rpt-29",
                "user-1",
                Instant.parse("2026-12-24T02:00:00Z"),
                "001-rental-1",
                new BigDecimal("37.5665000"),
                new BigDecimal("126.9780000"),
                "001-st-1",
                "{\"bleLockState\":\"LOCKED\"}",
                "잠갔는데 반납이 안 됩니다.");

        assertThat(outcome.kind()).isEqualTo(Kind.CONFIRMED);
        assertThat(outcome.result()).isEqualTo("THEFT_HOLD");
        assertThat(outcome.theftHold()).isTrue();
        assertThat(outcome.ridingAtReport()).isTrue();

        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/user-reports/return-failures"))
                .withHeader("Idempotency-Key", equalTo("rpt-29"))
                .withRequestBody(matchingJsonPath("$.rentalId", equalTo("001-rental-1")))
                .withRequestBody(matchingJsonPath("$.lockedStationId", equalTo("001-st-1")))
                .withRequestBody(matchingJsonPath("$.sessionEndEvidence.bleLockState", equalTo("LOCKED"))));
    }

    @Test
    @DisplayName("API-RNT-30 이용·반납 신고 처리 반영의 처리 방식 코드 매핑(RETURN_FIX 등)과 수락/거절 응답을 검증한다")
    void apiRnt30ResolveUserReport() {
        wireMock.stubFor(post(urlEqualTo("/internal/rental/user-reports/rpt-30/resolutions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "result": "FIX_ACCEPTED",
                                    "rental": {"rentalId": "001-r-1", "status": "ENDED"},
                                    "fee": {"feeRevision": 2, "feeAmount": 1000, "isFeeChanged": true},
                                    "bike": {"bikeNo": "001-000123", "usageStatus": "IDLE"}
                                  }
                                }
                                """)));

        RentalDecisionOutcome accepted = adapter.resolveUserReport(
                "rpt-30",
                "dec-30",
                HandlingMethod.RETURN_CORRECTION,
                "001-st-10",
                Instant.parse("2026-12-24T03:00:00.123456Z"),
                "admin-1");

        assertThat(accepted.kind()).isEqualTo(DecisionOutcomeKind.ACCEPTED);
        assertThat(accepted.rentalResult()).isEqualTo("FIX_ACCEPTED");
        assertThat(accepted.resultDetail()).contains("\"feeRevision\":2");

        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/user-reports/rpt-30/resolutions"))
                .withHeader("Idempotency-Key", equalTo("dec-30"))
                .withRequestBody(matchingJsonPath("$.handlerId", equalTo("admin-1")))
                .withRequestBody(matchingJsonPath("$.resolution", equalTo("RETURN_FIX")))
                .withRequestBody(matchingJsonPath("$.returnStationId", equalTo("001-st-10")))
                .withRequestBody(matchingJsonPath("$.checkedAt", equalTo("2026-12-24T12:00:00.123456+09:00"))));

        // CLOSE_ONLY → NO_FIX 및 거절 응답 검증
        wireMock.stubFor(post(urlEqualTo("/internal/rental/user-reports/rpt-30b/resolutions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "result": "REJECTED",
                                    "rejectCode": "RENTAL_IN_USE",
                                    "rental": {"rentalId": "001-r-2", "status": "IN_USE"}
                                  }
                                }
                                """)));

        RentalDecisionOutcome rejected =
                adapter.resolveUserReport("rpt-30b", "dec-30b", HandlingMethod.CLOSE_ONLY, null, null, "admin-1");
        assertThat(rejected.kind()).isEqualTo(DecisionOutcomeKind.REJECTED);
        assertThat(rejected.rejectCode()).isEqualTo("RENTAL_IN_USE");
        assertThat(rejected.resultDetail()).contains("\"status\":\"IN_USE\"");
        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/user-reports/rpt-30b/resolutions"))
                .withRequestBody(matchingJsonPath("$.resolution", equalTo("NO_FIX"))));
    }

    @Test
    @DisplayName("API-RNT-31 도난 신고 및 API-RNT-32 고장 신고 호출 경로·본문·응답을 검증한다")
    void apiRnt31TheftAndApiRnt32Breakdown() {
        wireMock.stubFor(post(urlEqualTo("/internal/rental/theft-reports"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"data": {"result": "ENDED", "bike": {"bikeNo": "001-000777"}}}
                                """)));

        RentalIntakeOutcome theft =
                adapter.reportTheft("rpt-31", "001-r-31", "user-1", Instant.parse("2026-12-24T04:00:00Z"));
        assertThat(theft.kind()).isEqualTo(Kind.CONFIRMED);
        assertThat(theft.ridingAtReport()).isTrue();
        assertThat(theft.bikeNo()).isEqualTo("001-000777");
        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/theft-reports"))
                .withHeader("Idempotency-Key", equalTo("rpt-31"))
                .withRequestBody(matchingJsonPath("$.rentalId", equalTo("001-r-31"))));

        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000888/breakdown-reports"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"data": {"result": "REJECTED", "rejectCode": "BIKE_NOT_REGISTERED"}}
                                """)));

        RentalIntakeOutcome breakdown = adapter.reportBreakdown(
                "001-000888", "rpt-32", ReportSubType.BRAKE, Instant.parse("2026-12-24T04:00:00Z"));
        assertThat(breakdown.kind()).isEqualTo(Kind.REJECTED);
        assertThat(breakdown.rejectCode()).isEqualTo("BIKE_NOT_REGISTERED");
        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/bikes/001-000888/breakdown-reports"))
                .withHeader("Idempotency-Key", equalTo("rpt-32"))
                .withRequestBody(matchingJsonPath("$.faultType", equalTo("BRAKE"))));
    }

    @Test
    @DisplayName("API-RNT-33 현장 확인 결과 반영의 경로·멱등 키·본문과 LOST_SET/RELOCATED 응답을 검증한다")
    void apiRnt33SiteCheck() {
        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000555/site-checks"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "result": "RELOCATED",
                                    "bike": {"bikeNo": "001-000555", "currentStationId": "001-st-99"}
                                  }
                                }
                                """)));

        RentalDecisionOutcome outcome = adapter.submitSiteCheck(
                "001-000555",
                "rpt-33",
                "dec-33",
                SiteResult.RELOCATED,
                Instant.parse("2026-12-24T05:00:00Z"),
                "001-st-99");

        assertThat(outcome.kind()).isEqualTo(DecisionOutcomeKind.ACCEPTED);
        assertThat(outcome.rentalResult()).isEqualTo("RELOCATED");
        assertThat(outcome.resultDetail()).contains("001-st-99");

        wireMock.verify(postRequestedFor(urlEqualTo("/internal/rental/bikes/001-000555/site-checks"))
                .withHeader("Idempotency-Key", equalTo("dec-33"))
                .withRequestBody(matchingJsonPath("$.reportId", equalTo("rpt-33")))
                .withRequestBody(matchingJsonPath("$.siteResult", equalTo("RELOCATED")))
                .withRequestBody(matchingJsonPath("$.stationId", equalTo("001-st-99"))));
    }

    @Test
    @DisplayName("API 명세서 3.4장 HTTP 오류 코드 분류: 4종 명시 코드는 REJECTED, 그 외 404/403/503은 UNAVAILABLE로 판정한다")
    void errorCodeClassificationOverHttp() {
        // 409 RNT_REQUEST_CONFLICT → 명시적 REJECTED
        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000111/site-checks"))
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"code": "RNT_REQUEST_CONFLICT", "message": "conflict"}
                                """)));

        RentalDecisionOutcome conflict = adapter.submitSiteCheck(
                "001-000111", "rpt-c", "dec-c", SiteResult.NOT_FOUND, Instant.parse("2026-12-24T05:00:00Z"), null);
        assertThat(conflict.kind()).isEqualTo(DecisionOutcomeKind.REJECTED);
        assertThat(conflict.rejectCode()).isEqualTo("RNT_REQUEST_CONFLICT");

        // 404 RNT_NOT_FOUND → 명세 4종 외이므로 UNAVAILABLE
        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000222/site-checks"))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"code": "RNT_NOT_FOUND", "message": "not found"}
                                """)));

        RentalDecisionOutcome notFound = adapter.submitSiteCheck(
                "001-000222", "rpt-nf", "dec-nf", SiteResult.NOT_FOUND, Instant.parse("2026-12-24T05:00:00Z"), null);
        assertThat(notFound.kind()).isEqualTo(DecisionOutcomeKind.UNAVAILABLE);

        // 403 RNT_ACCESS_DENIED → 인증/권한 장애이므로 UNAVAILABLE
        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000333/site-checks"))
                .willReturn(aResponse()
                        .withStatus(403)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {"code": "RNT_ACCESS_DENIED", "message": "denied"}
                                """)));

        RentalDecisionOutcome accessDenied = adapter.submitSiteCheck(
                "001-000333", "rpt-ad", "dec-ad", SiteResult.NOT_FOUND, Instant.parse("2026-12-24T05:00:00Z"), null);
        assertThat(accessDenied.kind()).isEqualTo(DecisionOutcomeKind.UNAVAILABLE);

        // 503 Service Unavailable → UNAVAILABLE
        wireMock.stubFor(post(urlEqualTo("/internal/rental/bikes/001-000444/site-checks"))
                .willReturn(aResponse().withStatus(503)));

        RentalDecisionOutcome unavailable = adapter.submitSiteCheck(
                "001-000444", "rpt-503", "dec-503", SiteResult.NOT_FOUND, Instant.parse("2026-12-24T05:00:00Z"), null);
        assertThat(unavailable.kind()).isEqualTo(DecisionOutcomeKind.UNAVAILABLE);
    }
}
