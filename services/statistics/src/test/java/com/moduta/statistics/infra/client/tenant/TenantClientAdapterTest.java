package com.moduta.statistics.infra.client.tenant;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryPage;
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

class TenantClientAdapterTest {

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
    @DisplayName("API-TNT-31 실제 상태 변경 이력 응답을 TenantHistoryPage로 변환한다")
    void fetchesCompleteHistoryPage() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status-histories?afterAppliedNo=0"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "appliedNo": 3,
                                    "isComplete": true,
                                    "incompleteAfterAppliedNo": null,
                                    "histories": [
                                      { "previousAppliedNo": null, "appliedNo": 1, "operationStatus": "REGISTERED", "appliedAt": "2026-12-18T09:00:00+09:00" },
                                      { "previousAppliedNo": 1, "appliedNo": 2, "operationStatus": "READY", "appliedAt": "2026-12-19T09:00:00+09:00" },
                                      { "previousAppliedNo": 2, "appliedNo": 3, "operationStatus": "ACTIVE", "appliedAt": "2026-12-20T09:00:00+09:00" }
                                    ]
                                  }
                                }
                                """)));

        Optional<TenantHistoryPage> result = adapter.fetchStatusHistories("001", 0L);

        assertThat(result).isPresent();
        TenantHistoryPage page = result.get();
        assertThat(page.complete()).isTrue();
        assertThat(page.incompleteAfterAppliedNo()).isNull();
        assertThat(page.items()).hasSize(3);
        assertThat(page.items().get(0).previousAppliedNo()).isNull();
        assertThat(page.items().get(2).operationStatus()).isEqualTo(TenantStatus.ACTIVE);
        assertThat(page.items().get(2).appliedAt()).isEqualTo(Instant.parse("2026-12-20T00:00:00Z"));
    }

    @Test
    @DisplayName("API-TNT-31 isComplete=false 응답에서 incompleteAfterAppliedNo를 함께 읽는다")
    void parsesIncompleteHistoryPage() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status-histories?afterAppliedNo=1"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "appliedNo": 5,
                                    "isComplete": false,
                                    "incompleteAfterAppliedNo": 2,
                                    "histories": [
                                      { "previousAppliedNo": 1, "appliedNo": 2, "operationStatus": "READY", "appliedAt": "2026-12-19T09:00:00+09:00" }
                                    ]
                                  }
                                }
                                """)));

        Optional<TenantHistoryPage> result = adapter.fetchStatusHistories("001", 1L);

        assertThat(result).isPresent();
        assertThat(result.get().complete()).isFalse();
        assertThat(result.get().incompleteAfterAppliedNo()).isEqualTo(2L);
    }

    @Test
    @DisplayName("API-TNT-31 503·404·tenantId 불일치·필드 타입 오류 시 빈 Optional을 반환한다")
    void returnsEmptyOnErrorOrMalformedResponse() {
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/001/status-histories?afterAppliedNo=0"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(adapter.fetchStatusHistories("001", 0L)).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/002/status-histories?afterAppliedNo=0"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "999",
                                    "appliedNo": 1,
                                    "isComplete": true,
                                    "incompleteAfterAppliedNo": null,
                                    "histories": []
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatusHistories("002", 0L)).isEmpty();

        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/003/status-histories?afterAppliedNo=0"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "003",
                                    "appliedNo": 2,
                                    "isComplete": true,
                                    "incompleteAfterAppliedNo": null,
                                    "histories": [
                                      { "previousAppliedNo": "1", "appliedNo": 2, "operationStatus": "READY", "appliedAt": "2026-12-19T09:00:00+09:00" }
                                    ]
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatusHistories("003", 0L)).isEmpty();

        // isComplete=false인데 incompleteAfterAppliedNo가 null이면 불완전 경계를 특정할 수 없어 거절한다
        wireMock.stubFor(get(urlEqualTo("/internal/tenant/tenants/004/status-histories?afterAppliedNo=0"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "004",
                                    "appliedNo": 2,
                                    "isComplete": false,
                                    "incompleteAfterAppliedNo": null,
                                    "histories": [
                                      { "previousAppliedNo": null, "appliedNo": 1, "operationStatus": "REGISTERED", "appliedAt": "2026-12-18T09:00:00+09:00" }
                                    ]
                                  }
                                }
                                """)));
        assertThat(adapter.fetchStatusHistories("004", 0L)).isEmpty();
    }
}
