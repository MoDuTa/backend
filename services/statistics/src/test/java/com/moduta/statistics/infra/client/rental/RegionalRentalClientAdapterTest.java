package com.moduta.statistics.infra.client.rental;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalCountsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.DailyRentalsPage;
import com.moduta.statistics.application.port.RegionalRentalPort.FetchResult;
import com.moduta.statistics.application.port.RegionalRentalPort.FetchStatus;
import com.moduta.statistics.application.port.RegionalRentalPort.UnusedFixesPage;
import java.net.http.HttpClient;
import java.time.Instant;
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

class RegionalRentalClientAdapterTest {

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
    @DisplayName("API-RNT-40 날짜별 종료 대여 건수와 마감 표시를 파싱하고 503은 UNAVAILABLE, 400은 FAILED로 구분한다")
    void fetchesDailyRentalCountsAndClassifiesErrors() {
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals/counts?from=2026-12-17&to=2026-12-18"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "baseAt": "2026-12-19T02:00:00+09:00",
                                    "items": [
                                      { "date": "2026-12-17", "endedCount": 12 },
                                      { "date": "2026-12-18", "endedCount": 5 }
                                    ],
                                    "isReconClosed": true,
                                    "reconClosedDate": "2026-12-18"
                                  }
                                }
                                """)));

        FetchResult<DailyRentalCountsPage> ok =
                adapter.fetchDailyRentalCounts("001", LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 18));
        assertThat(ok.isOk()).isTrue();
        assertThat(ok.body().endedCounts()).containsEntry(LocalDate.of(2026, 12, 17), 12);
        assertThat(ok.body().endedCounts()).containsEntry(LocalDate.of(2026, 12, 18), 5);
        assertThat(ok.body().reconClosed()).isTrue();
        assertThat(ok.body().reconClosedDate()).isEqualTo(LocalDate.of(2026, 12, 18));

        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals/counts?from=2026-12-17&to=2026-12-18"))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(adapter.fetchDailyRentalCounts("002", LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 18))
                        .status())
                .isEqualTo(FetchStatus.UNAVAILABLE);

        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals/counts?from=2026-12-17&to=2026-12-18"))
                .withHeader("X-Tenant-ID", equalTo("003"))
                .willReturn(aResponse().withStatus(400)));
        assertThat(adapter.fetchDailyRentalCounts("003", LocalDate.of(2026, 12, 17), LocalDate.of(2026, 12, 18))
                        .status())
                .isEqualTo(FetchStatus.FAILED);
    }

    @Test
    @DisplayName("API-RNT-41 날짜별 대여 목록과 nextCursor를 파싱하고 잘못된 대여 번호 접두어는 FAILED로 거절한다")
    void fetchesDailyRentalsAndValidatesPrefix() {
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals?usage=RECOUNT&date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 2,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      {
                                        "rentalId": "001-r1",
                                        "userId": "U1",
                                        "startedAt": "2026-12-18T14:00:00+09:00",
                                        "isNoCharge": false,
                                        "isCorrection": false
                                      }
                                    ]
                                  },
                                  "page": { "nextCursor": "001-r1", "size": 1000 }
                                }
                                """)));

        FetchResult<DailyRentalsPage> ok =
                adapter.fetchDailyRentals("001", "RECOUNT", LocalDate.of(2026, 12, 18), null, 1000);
        assertThat(ok.isOk()).isTrue();
        assertThat(ok.body().totalCount()).isEqualTo(2);
        assertThat(ok.body().nextCursor()).isEqualTo("001-r1");
        assertThat(ok.body().items()).hasSize(1);
        assertThat(ok.body().items().get(0).startedAt()).isEqualTo(Instant.parse("2026-12-18T05:00:00Z"));

        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals?usage=RECOUNT&date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "002",
                                    "totalCount": 1,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      {
                                        "rentalId": "001-wrong-prefix",
                                        "userId": "U1",
                                        "startedAt": "2026-12-18T14:00:00+09:00",
                                        "isNoCharge": false,
                                        "isCorrection": false
                                      }
                                    ]
                                  },
                                  "page": { "nextCursor": null, "size": 1000 }
                                }
                                """)));
        assertThat(adapter.fetchDailyRentals("002", "RECOUNT", LocalDate.of(2026, 12, 18), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);
    }

    @Test
    @DisplayName("API-RNT-42 미이용 정정 목록과 originalStartDate를 파싱한다")
    void fetchesUnusedFixes() {
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals/unused-fixes?date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 1,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      { "rentalId": "001-r9", "originalStartDate": "2026-12-15" }
                                    ]
                                  },
                                  "page": { "nextCursor": null, "size": 1000 }
                                }
                                """)));

        FetchResult<UnusedFixesPage> ok = adapter.fetchUnusedFixes("001", LocalDate.of(2026, 12, 18), null, 1000);
        assertThat(ok.isOk()).isTrue();
        assertThat(ok.body().totalCount()).isEqualTo(1);
        assertThat(ok.body().items()).hasSize(1);
        assertThat(ok.body().items().get(0).rentalId()).isEqualTo("001-r9");
        assertThat(ok.body().items().get(0).originalStartDate()).isEqualTo(LocalDate.of(2026, 12, 15));
    }

    @Test
    @DisplayName("API-RNT-41(D-STT-22): 탈퇴 회원의 userId=null은 RECOUNT·CORRECTED에서 허용하고, 빈 문자열·숫자·필수값 누락은 FAILED로 거절한다")
    void allowsNullUserIdAndRejectsInvalidUserIdOrMissingRequiredFields() {
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals?usage=RECOUNT&date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "totalCount": 1,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      {
                                        "rentalId": "001-w1",
                                        "userId": null,
                                        "startedAt": "2026-12-18T14:00:00+09:00",
                                        "isNoCharge": false,
                                        "isCorrection": false
                                      }
                                    ]
                                  },
                                  "page": { "nextCursor": null, "size": 1000 }
                                }
                                """)));

        FetchResult<DailyRentalsPage> nullUserOk =
                adapter.fetchDailyRentals("001", "RECOUNT", LocalDate.of(2026, 12, 18), null, 1000);
        assertThat(nullUserOk.isOk()).isTrue();
        assertThat(nullUserOk.body().items()).hasSize(1);
        assertThat(nullUserOk.body().items().get(0).userId()).isNull();

        // userId가 빈 문자열이면 FAILED
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals?usage=CORRECTED&date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "002",
                                    "totalCount": 1,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      {
                                        "rentalId": "002-w1",
                                        "userId": "",
                                        "startedAt": "2026-12-18T14:00:00+09:00",
                                        "isNoCharge": false,
                                        "isCorrection": true
                                      }
                                    ]
                                  },
                                  "page": { "nextCursor": null, "size": 1000 }
                                }
                                """)));
        assertThat(adapter.fetchDailyRentals("002", "CORRECTED", LocalDate.of(2026, 12, 18), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);

        // rentalId 또는 startedAt 누락이면 FAILED
        wireMock.stubFor(get(urlEqualTo("/internal/rental/daily-rentals?usage=RECOUNT&date=2026-12-18&size=1000"))
                .withHeader("X-Tenant-ID", equalTo("003"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "003",
                                    "totalCount": 1,
                                    "isReconClosed": false,
                                    "reconClosedDate": null,
                                    "items": [
                                      {
                                        "rentalId": "003-w1",
                                        "userId": null,
                                        "startedAt": null,
                                        "isNoCharge": false,
                                        "isCorrection": false
                                      }
                                    ]
                                  },
                                  "page": { "nextCursor": null, "size": 1000 }
                                }
                                """)));
        assertThat(adapter.fetchDailyRentals("003", "RECOUNT", LocalDate.of(2026, 12, 18), null, 1000)
                        .status())
                .isEqualTo(FetchStatus.FAILED);
    }
}
