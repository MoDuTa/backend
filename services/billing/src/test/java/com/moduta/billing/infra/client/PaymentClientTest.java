package com.moduta.billing.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 Payment API 명세서의 API-PAY-07 예시를 이용권 구매로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class PaymentClientTest {

    private static final String PAYMENTS = "/internal/payment/payments";
    private static final String PAYMENT = """
            {"data":{"paymentId":"PAY-1","sourceType":"PASS_PURCHASE","sourceId":"O1","userId":"U1","tenantId":"001",
                     "status":"PENDING","expiresAt":"2026-12-19T10:03:00+09:00","closedAt":null,
                     "items":[{"paymentItemId":"ITEM-1","itemType":"PASS","sourceItemId":"O1","amount":30000,
                               "cardAmount":null,"mileageAmount":null}],
                     "mileageLastSeq":null}}""";

    @RegisterExtension
    static final WireMockExtension PAYMENT_SERVER =
            WireMockExtension.newInstance().build();

    @Autowired
    PaymentPort payments;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.payment.central", PAYMENT_SERVER::getPort);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "APPROVING"})
    @DisplayName("API-PAY-07 주문 번호를 원 업무 번호와 항목 번호로 보내고, 끝나지 않은 결제면 결제 번호를 받는다")
    void creates(String status) {
        stub(okJson(PAYMENT.replace("PENDING", status)).withStatus(201));

        assertThat(create()).isEqualTo(new PaymentPort.Created("PAY-1"));
        PAYMENT_SERVER.verify(postRequestedFor(urlPathEqualTo(PAYMENTS))
                .withHeader("X-Internal-Service", equalTo("billing"))
                .withHeader("Idempotency-Key", absent())
                .withRequestBody(equalToJson("""
                        {"sourceType":"PASS_PURCHASE","sourceId":"O1","userId":"U1","tenantId":"001",
                         "items":[{"itemType":"PASS","sourceItemId":"O1","amount":30000}]}""")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUCCEEDED", "FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("API-PAY-07 이미 끝난 결제면 이벤트와 같은 최종 결과로 받는다")
    void readsClosed(String status) {
        stub(okJson(closed(status)));

        assertThat(create())
                .usingRecursiveComparison()
                .isEqualTo(new PaymentPort.Closed(ApplyPaymentResultCommand.of(
                        "PAY-1",
                        "O1",
                        "U1",
                        "001",
                        status,
                        OffsetDateTime.parse("2026-12-19T01:01:12Z"),
                        List.of(new ApplyPaymentResultCommand.Item("ITEM-1", "PASS", "O1", 30_000)))));
    }

    @ParameterizedTest
    @CsvSource({"409, PAY_SOURCE_CONFLICT", "400, PAY_INVALID_INPUT", "400, PAY_AMOUNT_NOT_POSITIVE"})
    @DisplayName("API-PAY-07·F-BIL-02 E2 만들지 않은 것이 확실한 오류만 거절로 본다")
    void readsRejection(int status, String code) {
        stub(error(status, code));

        assertThat(create()).isEqualTo(new PaymentPort.Rejected());
    }

    @ParameterizedTest
    @CsvSource({"401, PAY_UNAUTHENTICATED", "404, PAY_NOT_FOUND", "409, PAY_OTHER", "500, PAY_ERROR", "503, PAY_ERROR"})
    @DisplayName("API-PAY-07·F-BIL-02 E3 그 밖의 오류는 만들어졌는지 모르는 것으로 본다")
    void readsUnconfirmed(int status, String code) {
        stub(error(status, code));

        assertThat(create()).isEqualTo(new PaymentPort.Unconfirmed());
    }

    @Test
    @DisplayName("API-PAY-07·F-BIL-02 E3 연결이 끊기거나 답이 계약과 다르면 만들어졌는지 모르는 것으로 본다")
    void readsBrokenAnswer() {
        List<ResponseDefinitionBuilder> broken = List.of(
                new ResponseDefinitionBuilder().withFault(Fault.CONNECTION_RESET_BY_PEER),
                okJson("{\"data\":null}"),
                okJson("not json"),
                okJson(PAYMENT.replace("\"sourceId\":\"O1\"", "\"sourceId\":\"O2\"")),
                okJson(PAYMENT.replace("PASS_PURCHASE", "ARREARS_PAYMENT")),
                okJson(PAYMENT.replace("\"PAY-1\"", "null")),
                okJson(PAYMENT.replace("PENDING", "UNKNOWN")),
                okJson(PAYMENT.replace("PENDING", "SUCCEEDED")),
                okJson(closed("SUCCEEDED").replace("\"amount\":30000", "\"amount\":null")));
        for (ResponseDefinitionBuilder answer : broken) {
            stub(answer);
            assertThat(create()).isEqualTo(new PaymentPort.Unconfirmed());
        }
    }

    private PaymentPort.Creation create() {
        return payments.createForPass("O1", "U1", "001", 30_000);
    }

    private static String closed(String status) {
        return PAYMENT.replace("PENDING", status)
                .replace("\"closedAt\":null", "\"closedAt\":\"2026-12-19T10:01:12+09:00\"");
    }

    private static ResponseDefinitionBuilder error(int status, String code) {
        return jsonResponse("{\"code\":\"%s\",\"message\":\"오류\"}".formatted(code), status);
    }

    private static void stub(ResponseDefinitionBuilder answer) {
        PAYMENT_SERVER.stubFor(post(urlPathEqualTo(PAYMENTS)).willReturn(answer));
    }
}
