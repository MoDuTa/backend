package com.moduta.mileage.infra.client.payment;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundPage;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundSummary;
import com.moduta.mileage.application.port.PaymentPort.PaymentStatusItem;
import java.net.http.HttpClient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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

class PaymentClientWireMockTest {

    private static WireMockServer wireMock;
    private static PaymentClientAdapter adapter;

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
                            "payment", response.getStatusCode().value(), code);
                })
                .build();

        PaymentClient client = HttpServiceProxyFactory.builderFor(RestClientAdapter.create(restClient))
                .build()
                .createClient(PaymentClient.class);
        adapter = new PaymentClientAdapter(client);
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
    @DisplayName("API-PAY-09 결제 상태 여러 건 조회: SUCCEEDED·PENDING·isFound=false 응답을 파싱하고 503은 empty 반환")
    void queriesPaymentStatuses() {
        wireMock.stubFor(post(urlEqualTo("/internal/payment/payment-status-queries"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": [
                                    {
                                      "paymentId": "pay-1",
                                      "isFound": true,
                                      "status": "SUCCEEDED",
                                      "closedAt": "2026-12-19T10:00:00+09:00",
                                      "mileageLastSeq": 2
                                    },
                                    {
                                      "paymentId": "pay-2",
                                      "isFound": false,
                                      "status": null,
                                      "closedAt": null,
                                      "mileageLastSeq": null
                                    }
                                  ]
                                }
                                """)));

        Optional<List<PaymentStatusItem>> result = adapter.queryPaymentStatuses(List.of("pay-1", "pay-2"));

        assertThat(result).isPresent();
        assertThat(result.get()).hasSize(2);
        assertThat(result.get().get(0).found()).isTrue();
        assertThat(result.get().get(0).status()).isEqualTo("SUCCEEDED");
        assertThat(result.get().get(0).mileageLastSeq()).isEqualTo(2L);
        assertThat(result.get().get(0).closedAt()).isEqualTo(Instant.parse("2026-12-19T01:00:00Z"));
        assertThat(result.get().get(1).found()).isFalse();

        wireMock.stubFor(post(urlEqualTo("/internal/payment/payment-status-queries"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(adapter.queryPaymentStatuses(List.of("pay-1"))).isEmpty();
    }

    @Test
    @DisplayName("API-PAY-13 하루 환불 합계 조회: 10진 문자열 mileageRestoreAmountTotal 파싱 및 503 empty 반환")
    void fetchesDailyRefundSummary() {
        wireMock.stubFor(get(urlEqualTo("/internal/payment/daily-refund-summaries?tenantId=001&date=2026-12-18"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": {
                                    "tenantId": "001",
                                    "date": "2026-12-18",
                                    "refundCount": 3,
                                    "mileageRestoreAmountTotal": "1500"
                                  }
                                }
                                """)));

        Optional<DailyRefundSummary> summary = adapter.fetchDailyRefundSummary("001", LocalDate.of(2026, 12, 18));

        assertThat(summary).isPresent();
        assertThat(summary.get().refundCount()).isEqualTo(3);
        assertThat(summary.get().mileageRestoreAmountTotal()).isEqualTo(1500L);

        wireMock.stubFor(get(urlEqualTo("/internal/payment/daily-refund-summaries?tenantId=002&date=2026-12-18"))
                .willReturn(aResponse().withStatus(503)));
        assertThat(adapter.fetchDailyRefundSummary("002", LocalDate.of(2026, 12, 18)))
                .isEmpty();
    }

    @Test
    @DisplayName("API-PAY-14 하루 환불 목록 조회: 항목과 page.nextCursor를 파싱한다")
    void fetchesDailyRefundsPage() {
        wireMock.stubFor(get(urlEqualTo("/internal/payment/daily-refunds?tenantId=001&date=2026-12-18&size=1000"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": [
                                    {
                                      "refundReasonId": "ref-1",
                                      "paymentId": "pay-1",
                                      "userId": "user-1",
                                      "tenantId": "001",
                                      "mileageRestoreAmount": 300,
                                      "completedAt": "2026-12-18T14:00:00+09:00"
                                    }
                                  ],
                                  "page": {
                                    "nextCursor": "cur-2",
                                    "size": 1000
                                  }
                                }
                                """)));

        Optional<DailyRefundPage> page = adapter.fetchDailyRefunds("001", LocalDate.of(2026, 12, 18), null, 1000);

        assertThat(page).isPresent();
        assertThat(page.get().nextCursor()).isEqualTo("cur-2");
        assertThat(page.get().items()).hasSize(1);
        assertThat(page.get().items().getFirst().refundReasonId()).isEqualTo("ref-1");
        assertThat(page.get().items().getFirst().mileageRestoreAmount()).isEqualTo(300);

        // nextCursor가 숫자 등 잘못된 타입이면 마지막 페이지(null)로 취급하지 않고 empty 반환
        wireMock.stubFor(get(urlEqualTo("/internal/payment/daily-refunds?tenantId=002&date=2026-12-18&size=1000"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody("""
                                {
                                  "data": [],
                                  "page": { "nextCursor": 12345, "size": 1000 }
                                }
                                """)));
        assertThat(adapter.fetchDailyRefunds("002", LocalDate.of(2026, 12, 18), null, 1000))
                .isEmpty();
    }
}
