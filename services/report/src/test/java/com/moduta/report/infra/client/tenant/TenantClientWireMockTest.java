package com.moduta.report.infra.client.tenant;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.report.application.port.TenantPort.TenantStatusSnapshot;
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
    @DisplayName("API-TNT-29 지자체 최신 상태와 유효 예정을 조회해 TenantStatusSnapshot으로 변환한다")
    void fetchesActiveStatusWithReservation() {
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
                                    "appliedAt": "2026-12-19T11:00:04+09:00",
                                    "latestChangeNo": 5,
                                    "reservation": {
                                      "reservationNo": 5,
                                      "targetStatus": "ENDED",
                                      "effectiveAt": "2026-12-31T00:00:00+09:00"
                                    }
                                  }
                                }
                                """)));

        Optional<TenantStatusSnapshot> result = adapter.fetchStatus("001");
        assertThat(result).isPresent();
        TenantStatusSnapshot snapshot = result.get();
        assertThat(snapshot.operationStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(snapshot.appliedNo()).isEqualTo(3L);
        assertThat(snapshot.appliedAt()).isEqualTo(Instant.parse("2026-12-19T02:00:04Z"));
        assertThat(snapshot.latestChangeNo()).isEqualTo(5L);
        assertThat(snapshot.reservationNo()).isEqualTo(5L);
        assertThat(snapshot.scheduledStatus()).isEqualTo(TenantStatus.ENDED);
        assertThat(snapshot.scheduledAt()).isEqualTo(Instant.parse("2026-12-30T15:00:00Z"));

        wireMock.verify(getRequestedFor(urlEqualTo("/internal/tenant/tenants/001/status")));
    }

    @Test
    @DisplayName("API-TNT-29 reservation이 null이고 부가 필드가 포함된 200 응답도 정상 파싱한다")
    void fetchesEndedStatusWithoutReservationAndIgnoresExtraFields() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "operationStatus": "ENDED",
                                    "appliedNo": 10,
                                    "appliedAt": "2026-12-31T00:00:00+09:00",
                                    "latestChangeNo": 10,
                                    "flags": ["READ_ONLY"],
                                    "firstActivatedAt": "2026-01-01T00:00:00+09:00",
                                    "terminationType": "NORMAL",
                                    "endedAt": "2026-12-31T00:00:00+09:00",
                                    "cleanupCompletedAt": null,
                                    "reservation": null,
                                    "reservationResult": null,
                                    "checkedAt": "2026-12-31T03:15:00+09:00"
                                  }
                                }
                                """)));

        Optional<TenantStatusSnapshot> result = adapter.fetchStatus("001");
        assertThat(result).isPresent();
        TenantStatusSnapshot snapshot = result.get();
        assertThat(snapshot.operationStatus()).isEqualTo(TenantStatus.ENDED);
        assertThat(snapshot.appliedNo()).isEqualTo(10L);
        assertThat(snapshot.latestChangeNo()).isEqualTo(10L);
        assertThat(snapshot.reservationNo()).isNull();
        assertThat(snapshot.scheduledStatus()).isNull();
        assertThat(snapshot.scheduledAt()).isNull();
    }

    @Test
    @DisplayName("API-TNT-29 503·403·404·비JSON 200 또는 지자체 불일치 응답은 사본을 유지하도록 empty를 반환한다")
    void returnsEmptyOnErrorOrTenantMismatch() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse()
                        .withStatus(503)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"code\":\"TNT_SOURCE_UNAVAILABLE\"}")));
        assertThat(adapter.fetchStatus("001")).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse().withStatus(403)));
        assertThat(adapter.fetchStatus("001")).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse().withStatus(404)));
        assertThat(adapter.fetchStatus("001")).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "text/html")
                        .withBody("<html>gateway error</html>")));
        assertThat(adapter.fetchStatus("001")).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "002",
                                    "operationStatus": "ENDED",
                                    "appliedNo": 9,
                                    "appliedAt": "2026-12-20T00:00:00+09:00",
                                    "latestChangeNo": 9,
                                    "reservation": null
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatus("001")).isEmpty();
    }
}
