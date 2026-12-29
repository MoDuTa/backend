package com.moduta.mileage.infra.client.rental;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.mileage.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.mileage.application.port.RegionalRentalPort.FetchResult;
import com.moduta.mileage.application.port.RegionalRentalPort.FetchStatus;
import java.net.http.HttpClient;
import java.time.LocalDate;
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

class RegionalRentalClientWireMockTest {

    private static WireMockServer wireMock;
    private static RegionalRentalClientAdapter adapter;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(wireMockConfig().dynamicPort());
        wireMock.start();
        JsonMapper json = JsonMapper.builder().build();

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

        RegionalRentalClient client = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(RegionalRentalClient.class);
        adapter = new RegionalRentalClientAdapter(client);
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
    @DisplayName("API-RNT-41 날짜별 대여 목록(FIRST_END): X-Tenant-ID 헤더·커서·마감 표시를 파싱한다")
    void parsesDailyRentalsPage() {
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withQueryParam("usage", equalTo("FIRST_END"))
                .withQueryParam("date", equalTo("2026-12-18"))
                .withQueryParam("size", equalTo("1000"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 2,
                                    "isReconClosed": true,
                                    "reconClosedDate": "2026-12-18",
                                    "items": [
                                      {
                                        "rentalId": "001-rnt-1",
                                        "userId": "user-1",
                                        "startedAt": "2026-12-18T14:00:00+09:00",
                                        "rentStationId": "001-st-1",
                                        "dueAt": "2026-12-18T15:00:00+09:00",
                                        "endedAt": "2026-12-18T14:40:00+09:00",
                                        "returnStationId": "001-st-2",
                                        "endReason": "RETURNED",
                                        "isLateReturn": false,
                                        "isNoCharge": false,
                                        "isCorrection": false
                                      }
                                    ]
                                  },
                                  "page": {"nextCursor": "001-rnt-1", "size": 1000}
                                }
                                """)));

        FetchResult result = adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 18), null, 1000);

        assertThat(result.isOk()).isTrue();
        DailyRentalsPage page = result.page();
        assertThat(page).isNotNull();
        assertThat(page.totalCount()).isEqualTo(2);
        assertThat(page.reconClosed()).isTrue();
        assertThat(page.reconClosedDate()).isEqualTo(LocalDate.of(2026, 12, 18));
        assertThat(page.nextCursor()).isEqualTo("001-rnt-1");
        assertThat(page.items()).hasSize(1);
        assertThat(page.items().getFirst().rentalId()).isEqualTo("001-rnt-1");
        assertThat(page.items().getFirst().endReason()).isEqualTo("RETURNED");
    }

    @Test
    @DisplayName("API-RNT-41 예외: 503은 UNAVAILABLE, 400·숫자 nextCursor·마감일 누락은 FAILED로 구분한다")
    void distinguishesUnavailableFromFailed() {
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-18"))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"RNT_TEMPORARILY_UNAVAILABLE\"}")));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 18), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.UNAVAILABLE);

        // 400 응답은 실제 무응답이 아닌 날짜 단위 실패(FAILED)
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-17"))
                .willReturn(aResponse()
                        .withStatus(400)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"RNT_INVALID_REQUEST\"}")));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 17), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);

        // 숫자 nextCursor는 계약 위반(FAILED)
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-19"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 0,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": []
                                  },
                                  "page": {"nextCursor": 123, "size": 1000}
                                }
                                """)));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 19), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);

        // isReconClosed=true인데 reconClosedDate가 null이면 계약 위반(FAILED)
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-20"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 0,
                                    "isReconClosed": true,
                                    "reconClosedDate": null,
                                    "items": []
                                  },
                                  "page": {"nextCursor": null, "size": 1000}
                                }
                                """)));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 20), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);

        // HTTP 200 잘못된 JSON은 응답 변환 실패(FAILED)
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-21"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{invalid-json")));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 21), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);

        // HTTP 200 text/plain은 지원하지 않는 Content-Type(FAILED)
        wireMock.stubFor(get(urlPathEqualTo("/internal/rental/daily-rentals"))
                .withQueryParam("date", equalTo("2026-12-22"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/plain")
                        .withBody("plain text error")));

        assertThat(adapter.fetchDailyRentals("001", "FIRST_END", LocalDate.of(2026, 12, 22), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);
    }
}
