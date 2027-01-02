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
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.pass.dto.ApplyPaymentResultCommand;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.common.testsupport.IntegrationTest;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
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
    private static final String REFUNDS = "/internal/payment/refunds";
    private static final String PAYMENT = """
            {"data":{"paymentId":"PAY-1","sourceType":"PASS_PURCHASE","sourceId":"O1","userId":"U1","tenantId":"001",
                     "status":"PENDING","expiresAt":"2026-12-19T10:03:00+09:00","closedAt":null,
                     "items":[{"paymentItemId":"ITEM-1","itemType":"PASS","sourceItemId":"O1","amount":30000,
                               "cardAmount":null,"mileageAmount":null}],
                     "mileageLastSeq":null}}""";

    private static final String ARREARS = """
            {"data":{"paymentId":"PAY-1","sourceType":"ARREARS_PAYMENT","sourceId":"Q1","userId":"U1","tenantId":"001",
                     "status":"PENDING","expiresAt":"2026-12-19T10:03:00+09:00","closedAt":null,
                     "items":[{"paymentItemId":"ITEM-2","itemType":"ARREARS","sourceItemId":"A2","amount":2000},
                              {"paymentItemId":"ITEM-1","itemType":"ARREARS","sourceItemId":"A1","amount":3000}],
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
                okJson(closed("SUCCEEDED").replace("\"amount\":30000", "\"amount\":null")),
                okJson(closed("SUCCEEDED").replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":[null]")),
                okJson(PAYMENT.replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":[null]")));
        for (ResponseDefinitionBuilder answer : broken) {
            stub(answer);
            assertThat(create()).isEqualTo(new PaymentPort.Unconfirmed());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "APPROVING"})
    @DisplayName("API-PAY-07·F-BIL-02 E3 끝나지 않은 결제의 회원, 지자체, 항목, 금액이 요청과 다르면 그 결제 번호를 쓰지 않는다")
    void refusesDifferentOpenPayment(String status) {
        String payment = PAYMENT.replace("PENDING", status);
        String item = payment.substring(payment.indexOf("[{") + 1, payment.indexOf("}]") + 1);
        for (String different : List.of(
                payment.replace("\"userId\":\"U1\"", "\"userId\":\"U2\""),
                payment.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""),
                payment.replace("\"itemType\":\"PASS\"", "\"itemType\":\"ARREARS\""),
                payment.replace("\"sourceItemId\":\"O1\"", "\"sourceItemId\":\"O2\""),
                payment.replace("30000", "29000"),
                payment.replace(item, item + "," + item),
                payment.replace(item, ""))) {
            assertThat(different).isNotEqualTo(payment);
            stub(okJson(different));
            assertThat(create()).isEqualTo(new PaymentPort.Unconfirmed());
        }
    }

    @Test
    @DisplayName("API-PAY-07·F-BIL-06 3단계 미납 결제 요청 번호와 미납마다의 금액을 담은 순서대로 보내고, 순서가 달라도 같은 결제로 받는다")
    void createsForArrears() {
        stub(okJson(ARREARS).withStatus(201));

        assertThat(createForArrears()).isEqualTo(new PaymentPort.Created("PAY-1"));
        PAYMENT_SERVER.verify(postRequestedFor(urlPathEqualTo(PAYMENTS)).withRequestBody(equalToJson("""
                {"sourceType":"ARREARS_PAYMENT","sourceId":"Q1","userId":"U1","tenantId":"001",
                 "items":[{"itemType":"ARREARS","sourceItemId":"A1","amount":3000},
                          {"itemType":"ARREARS","sourceItemId":"A2","amount":2000}]}""")));
        stub(okJson(ARREARS.replace("2000", "2500")));
        assertThat(createForArrears()).isEqualTo(new PaymentPort.Unconfirmed());
        stub(error(409, "PAY_SOURCE_CONFLICT"));
        assertThat(createForArrears()).isEqualTo(new PaymentPort.Rejected());
    }

    @Test
    @DisplayName("API-PAY-08·F-BIL-21 3단계 환불 사유 번호, 원 결제 항목, 차액을 보내고, 처리 중이면 결과를 모르는 것으로 본다")
    void requestsRefund() {
        stubRefund(okJson(refund("PROCESSING", "")).withStatus(201));

        assertThat(requestRefund()).isEmpty();
        PAYMENT_SERVER.verify(postRequestedFor(urlPathEqualTo(REFUNDS))
                .withHeader("X-Internal-Service", equalTo("billing"))
                .withHeader("Idempotency-Key", absent())
                .withRequestBody(equalToJson("""
                        {"refundReasonId":"R1:2:1","paymentId":"PAY-1","paymentItemId":"ITEM-1","amount":28000}""")));
    }

    @Test
    @DisplayName("API-PAY-08·F-BIL-19 완료되거나 실패한 환불이면 이벤트와 같은 최종 결과로 받는다")
    void readsClosedRefund() {
        stubRefund(okJson(refund("COMPLETED", "\"completedAt\":\"2026-12-19T10:01:12+09:00\",")));
        assertThat(requestRefund())
                .get()
                .usingRecursiveComparison()
                .isEqualTo(refundResult(new ApplyRefundResultCommand.Completed(
                        "REF-1", 28_000, 20_000, 8_000, OffsetDateTime.parse("2026-12-19T01:01:12Z"))));

        stubRefund(okJson(refund("FAILED", "\"failReason\":\"CANCEL_DECLINED\",\"declineReason\":\"ANOMALY\",")));
        assertThat(requestRefund())
                .get()
                .usingRecursiveComparison()
                .isEqualTo(refundResult(
                        new ApplyRefundResultCommand.Failed("REF-1", 28_000, "CANCEL_DECLINED", "ANOMALY")));
    }

    @ParameterizedTest
    @CsvSource({
        "404, PAY_PAYMENT_NOT_FOUND",
        "404, PAY_PAYMENT_ITEM_NOT_FOUND",
        "409, PAY_PAYMENT_NOT_SUCCEEDED",
        "409, PAY_REFUND_EXCEEDS_BALANCE",
        "409, PAY_REFUND_REASON_CONFLICT",
        "400, PAY_INVALID_INPUT"
    })
    @DisplayName("API-PAY-08·F-BIL-19 3단계 환불하지 않는 것이 확실한 오류는 그 코드를 사유로 한 실패로 본다")
    void readsRefundRejection(int status, String code) {
        stubRefund(error(status, code));

        assertThat(requestRefund())
                .get()
                .usingRecursiveComparison()
                .isEqualTo(refundResult(new ApplyRefundResultCommand.Failed(null, null, code, null)));
    }

    @Test
    @DisplayName("API-PAY-08·F-BIL-21 E1 그 밖의 오류나 계약과 다른 답은 환불됐는지 모르는 것으로 본다")
    void readsUnconfirmedRefund() {
        String completed = refund("COMPLETED", "\"completedAt\":\"2026-12-19T10:01:12+09:00\",");
        for (ResponseDefinitionBuilder answer : List.of(
                error(401, "PAY_UNAUTHENTICATED"),
                error(404, "PAY_NOT_FOUND"),
                error(503, "PAY_ERROR"),
                new ResponseDefinitionBuilder().withFault(Fault.CONNECTION_RESET_BY_PEER),
                okJson("{\"data\":null}"),
                okJson("not json"),
                okJson(completed.replace("R1:2:1", "R2:2:1")),
                okJson(completed.replace("COMPLETED", "UNKNOWN")),
                okJson(completed.replace("\"REF-1\"", "null")),
                okJson(refund("COMPLETED", "")),
                okJson(refund("FAILED", "")),
                okJson(refund("FAILED", "\"failReason\":\"CANCEL_DECLINED\",")
                        .replace("\"amount\":28000", "\"amount\":null")))) {
            stubRefund(answer);
            assertThat(requestRefund()).isEmpty();
        }
    }

    private Optional<ApplyRefundResultCommand> requestRefund() {
        return payments.requestRefund("R1:2:1", "PAY-1", "ITEM-1", 28_000);
    }

    private static ApplyRefundResultCommand refundResult(ApplyRefundResultCommand.Outcome outcome) {
        return ApplyRefundResultCommand.of("R1:2:1", "PAY-1", "ITEM-1", null, null, outcome);
    }

    /** Payment API 명세서의 API-PAY-08 응답. {@code extra}는 결과마다 다른 필드다. */
    private static String refund(String status, String extra) {
        return """
                {"data":{"refundId":"REF-1","refundReasonId":"R1:2:1","paymentId":"PAY-1","paymentItemId":"ITEM-1",
                         "amount":28000,"cardCancelAmount":20000,"mileageRestoreAmount":8000,"status":"%s",%s
                         "acceptedAt":"2026-12-19T10:01:10+09:00"}}""".formatted(status, extra);
    }

    private static void stubRefund(ResponseDefinitionBuilder answer) {
        PAYMENT_SERVER.stubFor(post(urlPathEqualTo(REFUNDS)).willReturn(answer));
    }

    private PaymentPort.Creation createForArrears() {
        return payments.createForArrears(
                "Q1",
                "U1",
                "001",
                List.of(new PaymentPort.ArrearsItem("A1", 3_000), new PaymentPort.ArrearsItem("A2", 2_000)));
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
