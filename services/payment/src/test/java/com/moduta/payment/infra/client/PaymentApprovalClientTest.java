package com.moduta.payment.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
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
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.payment.application.payment.CreatePayment;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.payment.SourceType;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 승인 요청에서 부르는 mileage와 결제 시뮬레이터. 응답은 상대 API 명세서의 예시를 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class PaymentApprovalClientTest {

    private static final String RESERVATIONS = "/internal/mileage/reservations";
    private static final String APPROVALS = "/internal/simulator/pg/approvals";
    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";
    private static final String USER_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String HELD = """
            {"data":{"paymentId":"%s","requestSeq":2,"status":"HELD","amount":500,"heldAt":"2026-12-19T10:00:01+09:00"}}
            """.formatted(PAYMENT_ID);

    @RegisterExtension
    static final WireMockExtension MILEAGE = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension SIMULATOR = WireMockExtension.newInstance().build();

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    CreatePayment createPayment;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.mileage.central", MILEAGE::getPort);
        registry.add("moduta.local.ports.simulator.central", SIMULATOR::getPort);
    }

    @Test
    @DisplayName("API-MIL-11 결제 번호와 요청 차수를 멱등 키로 보류를 요청한다. 번호는 모두 문자열로 보낸다")
    void holds() {
        MILEAGE.stubFor(post(urlPathEqualTo(RESERVATIONS)).willReturn(okJson(HELD)));

        assertThat(mileage.hold(PAYMENT_ID, 2, USER_ID, "001", 500)).isEqualTo(MileageHoldResult.HELD);

        MILEAGE.verify(postRequestedFor(urlPathEqualTo(RESERVATIONS))
                .withHeader("X-Internal-Service", equalTo("payment"))
                .withHeader("Idempotency-Key", equalTo(PAYMENT_ID + ":2"))
                .withRequestBody(equalToJson("""
                        {"paymentId":"%s","requestSeq":2,"userId":"%s","tenantId":"001","amount":500}
                        """.formatted(PAYMENT_ID, USER_ID))));
    }

    @ParameterizedTest
    @CsvSource({
        "409,MIL_BALANCE_INSUFFICIENT,INSUFFICIENT",
        "409,MIL_USER_WITHDRAWN,INSUFFICIENT",
        "409,MIL_PAYMENT_CLOSED,OUTDATED",
        "409,MIL_HOLD_SEQ_STALE,OUTDATED",
        "409,MIL_HOLD_CONFLICT,UNAVAILABLE",
        "400,MIL_INVALID_REQUEST,UNAVAILABLE",
        "400,MIL_IDEMPOTENCY_KEY_MISMATCH,UNAVAILABLE",
        "500,MIL_INTERNAL_ERROR,UNAVAILABLE",
        "503,MIL_SERVICE_UNAVAILABLE,UNAVAILABLE"
    })
    @DisplayName("API 명세서 3.9 API-MIL-11의 거절 코드를 표대로 옮긴다")
    void translatesHoldRejection(int status, String code, MileageHoldResult expected) {
        MILEAGE.stubFor(post(urlPathEqualTo(RESERVATIONS)).willReturn(error(status, code)));

        assertThat(mileage.hold(PAYMENT_ID, 2, USER_ID, "001", 500)).isEqualTo(expected);
        // 요청 안에서 다시 부르지 않는다
        MILEAGE.verify(1, postRequestedFor(urlPathEqualTo(RESERVATIONS)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"data\":null}", "{\"data\":{}}", "{\"data\":{\"status\":\"RELEASED\"}}", "{", ""})
    @DisplayName("F-PAY-01 E3 보류했다고 분명히 답하지 않으면 보류하지 못한 것으로 본다")
    void doesNotTrustBrokenHold(String body) {
        MILEAGE.stubFor(post(urlPathEqualTo(RESERVATIONS)).willReturn(okJson(body)));

        assertThat(mileage.hold(PAYMENT_ID, 2, USER_ID, "001", 500)).isEqualTo(MileageHoldResult.UNAVAILABLE);
    }

    @ParameterizedTest
    @EnumSource(Fault.class)
    @DisplayName("F-PAY-01 E3·E5 연결이 끊기면 보류는 못한 것으로, 카드 승인은 결과를 모르는 것으로 본다")
    void handlesNoResponse(Fault fault) {
        MILEAGE.stubFor(
                post(urlPathEqualTo(RESERVATIONS)).willReturn(aResponse().withFault(fault)));
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(aResponse().withFault(fault)));

        assertThat(mileage.hold(PAYMENT_ID, 2, USER_ID, "001", 500)).isEqualTo(MileageHoldResult.UNAVAILABLE);
        assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.APPROVE))
                .isEqualTo(CardApprovalResult.UNKNOWN);
    }

    @ParameterizedTest
    @EnumSource(
            value = CardApprovalResult.class,
            names = {"APPROVED", "DECLINED"})
    @DisplayName("API-SIM-16 카드 결제액과 모의 카드를 그대로 보내고 승인과 거절을 구분한다. 결제 번호는 문자열이다")
    void requestsApproval(CardApprovalResult expected) {
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(okJson(approval(expected.name()))));

        assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.NO_RESPONSE_DECLINE))
                .isEqualTo(expected);

        SIMULATOR.verify(postRequestedFor(urlPathEqualTo(APPROVALS))
                .withHeader("X-Internal-Service", equalTo("payment"))
                .withRequestBody(equalToJson("""
                        {"paymentId":"%s","amount":5000,"mockCard":"NO_RESPONSE_DECLINE"}""".formatted(PAYMENT_ID))));
    }

    @Test
    @DisplayName("D-PAY-11 카드 승인은 기본 제한 시간 3초를 넘겨도 기다린다")
    void waitsForSlowApproval() {
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS))
                .willReturn(okJson(approval("APPROVED")).withFixedDelay(3_500)));

        assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.APPROVE))
                .isEqualTo(CardApprovalResult.APPROVED);
    }

    @ParameterizedTest
    @CsvSource({
        "409,SIM_PAYMENT_MISMATCH",
        "400,SIM_INVALID_REQUEST",
        "401,SIM_INTERNAL_AUTH_REQUIRED",
        "404,SIM_NOT_FOUND",
        "500,SIM_INTERNAL_ERROR"
    })
    @DisplayName("API 명세서 3.9 API-SIM-16의 오류는 거절이 아니라 결과를 모르는 것이다")
    void doesNotTreatErrorAsDeclined(int status, String code) {
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(error(status, code)));

        assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.APPROVE))
                .isEqualTo(CardApprovalResult.UNKNOWN);
        // 한 결제에 한 번만 보낸다
        SIMULATOR.verify(1, postRequestedFor(urlPathEqualTo(APPROVALS)));
    }

    @Test
    @DisplayName("F-PAY-01 E5 본문 없는 503(Simulator D-SIM-35)과 알 수 없는 결과도 결과를 모르는 것이다")
    void doesNotTrustBrokenApproval() {
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(aResponse().withStatus(503)));
        assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.APPROVE))
                .isEqualTo(CardApprovalResult.UNKNOWN);

        for (String body : List.of("{\"data\":null}", "{\"data\":{}}", approval("NOT_FOUND"), "{", "")) {
            SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(okJson(body)));
            assertThat(simulator.requestApproval(PAYMENT_ID, 5000, MockCard.APPROVE))
                    .isEqualTo(CardApprovalResult.UNKNOWN);
        }
    }

    @Test
    @DisplayName("F-PAY-01 기본 흐름 실제 HTTP 호출로 보류와 승인을 거쳐 성공한다. 부르는 동안 트랜잭션을 열어 두지 않는다")
    void approvesThroughHttp() {
        MILEAGE.stubFor(post(urlPathEqualTo(RESERVATIONS)).willReturn(okJson(HELD)));
        SIMULATOR.stubFor(post(urlPathEqualTo(APPROVALS)).willReturn(okJson(approval("APPROVED"))));
        String paymentId = createPayment
                .execute(CreatePaymentCommand.builder()
                        .sourceType(SourceType.PASS_PURCHASE)
                        .sourceId("S1")
                        .userId(USER_ID)
                        .tenantId("001")
                        .items(List.of(CreatePaymentCommand.Item.builder()
                                .itemType(ItemType.PASS)
                                .sourceItemId("S1")
                                .amount(3000)
                                .build()))
                        .build())
                .getPayment()
                .getPaymentId();

        MyPaymentResult result = requestPaymentApproval.execute(RequestPaymentApprovalCommand.builder()
                .paymentId(paymentId)
                .userId(USER_ID)
                .mileageAmount(900)
                .mockCard(MockCard.APPROVE)
                .build());

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        MILEAGE.verify(postRequestedFor(urlPathEqualTo(RESERVATIONS))
                .withHeader("Idempotency-Key", equalTo(paymentId + ":1"))
                .withRequestBody(equalToJson("""
                        {"paymentId":"%s","requestSeq":1,"userId":"%s","tenantId":"001","amount":900}
                        """.formatted(paymentId, USER_ID))));
        SIMULATOR.verify(
                postRequestedFor(urlPathEqualTo(APPROVALS)).withRequestBody(equalToJson("""
                        {"paymentId":"%s","amount":2100,"mockCard":"APPROVE"}""".formatted(paymentId))));
    }

    private static String approval(String result) {
        return """
                {"data":{"paymentId":"%s","result":"%s","amount":5000,"requestedAt":"2026-12-19T14:00:00+09:00"}}
                """.formatted(PAYMENT_ID, result);
    }

    private static ResponseDefinitionBuilder error(int status, String code) {
        return jsonResponse("""
                {"code":"%s","message":"오류"}""".formatted(code), status);
    }
}
