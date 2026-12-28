package com.moduta.mileage.infra.client.tenant;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryPage;
import com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot;
import java.net.http.HttpClient;
import java.time.Instant;
import java.util.Optional;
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

class TenantClientWireMockTest {

    private static WireMockServer wireMock;
    private static TenantClientAdapter adapter;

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
                            "tenant", response.getStatusCode().value(), code);
                })
                .build();

        TenantClient client = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(TenantClient.class);
        adapter = new TenantClientAdapter(client);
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
    @DisplayName("API-TNT-29 지자체 최신 상태와 예정을 조회해 TenantStatusSnapshot으로 변환한다")
    void fetchesStatusWithReservation() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "operationStatus": "ACTIVE",
                                    "appliedNo": 3,
                                    "appliedAt": "2026-12-19T11:00:00+09:00",
                                    "latestChangeNo": 5,
                                    "flags": {
                                      "isRentalAllowed": true
                                    },
                                    "reservation": {
                                      "reservationNo": 11,
                                      "targetStatus": "PAUSED",
                                      "effectiveAt": "2026-12-20T00:00:00+09:00",
                                      "flags": {
                                        "isRentalAllowed": false
                                      }
                                    }
                                  }
                                }
                                """)));

        Optional<TenantStatusSnapshot> result = adapter.fetchStatus("001");

        assertThat(result).isPresent();
        TenantStatusSnapshot snap = result.get();
        assertThat(snap.operationStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(snap.earnAllowed()).isTrue();
        assertThat(snap.appliedNo()).isEqualTo(3L);
        assertThat(snap.appliedAt()).isEqualTo(Instant.parse("2026-12-19T02:00:00Z"));
        assertThat(snap.latestChangeNo()).isEqualTo(5L);
        assertThat(snap.reservationNo()).isEqualTo(11L);
        assertThat(snap.scheduledStatus()).isEqualTo(TenantStatus.PAUSED);
        assertThat(snap.scheduledEarnAllowed()).isFalse();
    }

    @Test
    @DisplayName("API-TNT-29 404·503·응답 tenantId 불일치 시 빈 Optional을 반환한다")
    void returnsEmptyOnStatusErrorOrMismatch() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse().withStatus(503).withBody("service unavailable")));
        assertThat(adapter.fetchStatus("001")).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/002/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "999",
                                    "operationStatus": "ACTIVE",
                                    "appliedNo": 1,
                                    "appliedAt": "2026-12-19T11:00:00+09:00",
                                    "latestChangeNo": 1,
                                    "flags": { "isRentalAllowed": true }
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatus("002")).isEmpty();
    }

    @Test
    @DisplayName("API-TNT-31 실제 상태 변경 이력을 조회하고 operationStatus=ACTIVE로 earnAllowed를 채운다")
    void fetchesStatusHistories() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status-histories?afterAppliedNo=1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "isComplete": true,
                                    "incompleteAfterAppliedNo": null,
                                    "nextAfterAppliedNo": 3,
                                    "histories": [
                                      {
                                        "appliedNo": 2,
                                        "previousAppliedNo": 1,
                                        "operationStatus": "ACTIVE",
                                        "appliedAt": "2026-12-19T09:00:00+09:00"
                                      },
                                      {
                                        "appliedNo": 3,
                                        "previousAppliedNo": 2,
                                        "operationStatus": "PAUSED",
                                        "appliedAt": "2026-12-19T10:00:00+09:00"
                                      }
                                    ]
                                  }
                                }
                                """)));

        Optional<TenantHistoryPage> result = adapter.fetchStatusHistories("001", 1L);

        assertThat(result).isPresent();
        TenantHistoryPage page = result.get();
        assertThat(page.complete()).isTrue();
        assertThat(page.nextAfterAppliedNo()).isEqualTo(3L);
        assertThat(page.items()).hasSize(2);
        assertThat(page.items().get(0).earnAllowed()).isTrue();
        assertThat(page.items().get(1).earnAllowed()).isFalse();
    }

    @Test
    @DisplayName("API-TNT-31 503 오류 또는 previousAppliedNo 타입 오류 시 빈 Optional을 반환한다")
    void returnsEmptyOnHistoryError() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status-histories"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(adapter.fetchStatusHistories("001", null)).isEmpty();

        // previousAppliedNo가 문자열 "2"인 형식 오류는 등록 이력(null)으로 취급하지 않고 페이지 전체 거절
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/002/status-histories"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "002",
                                    "isComplete": true,
                                    "incompleteAfterAppliedNo": null,
                                    "nextAfterAppliedNo": null,
                                    "histories": [
                                      {
                                        "appliedNo": 3,
                                        "previousAppliedNo": "2",
                                        "operationStatus": "ACTIVE",
                                        "appliedAt": "2026-12-19T09:00:00+09:00"
                                      }
                                    ]
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatusHistories("002", null)).isEmpty();
    }
}
