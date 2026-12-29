package com.moduta.payment.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.payment.application.port.ApprovalLookupResult;
import com.moduta.payment.application.port.CardCancelResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.refund.DeclineReason;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 카드 취소와 거래 조회(API-SIM-17~19). 응답은 Simulator API 명세서의 예시를 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class CardCancelClientTest {

    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632101";
    private static final String CANCEL_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632201";
    private static final String CANCELLATIONS = "/internal/simulator/pg/cancellations";
    private static final String CANCELLATION = CANCELLATIONS + "/" + CANCEL_ID;
    private static final String APPROVAL = "/internal/simulator/pg/approvals/" + PAYMENT_ID;

    @RegisterExtension
    static final WireMockExtension SIMULATOR = WireMockExtension.newInstance().build();

    @Autowired
    SimulatorPort simulator;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.simulator.central", SIMULATOR::getPort);
    }

    @Test
    @DisplayName("API-SIM-17 환불 번호를 멱등 키로 카드 취소액만 보낸다. 번호는 모두 문자열로 보낸다")
    void requestsCancel() {
        SIMULATOR.stubFor(post(urlPathEqualTo(CANCELLATIONS)).willReturn(okJson("""
                {"data":{"refundId":"%s","paymentId":"%s","result":"CANCELED","declineReason":null,"cancelAmount":2000,
                         "canceledTotal":2000,"processedAt":"2026-12-19T15:00:00+09:00"}}
                """.formatted(CANCEL_ID, PAYMENT_ID))));

        assertThat(simulator.requestCancel(CANCEL_ID, PAYMENT_ID, 2000)).isEqualTo(CardCancelResult.CANCELED);

        SIMULATOR.verify(postRequestedFor(urlPathEqualTo(CANCELLATIONS))
                .withHeader("X-Internal-Service", equalTo("payment"))
                .withRequestBody(equalToJson("""
                        {"refundId":"%s","paymentId":"%s","cancelAmount":2000}""".formatted(CANCEL_ID, PAYMENT_ID))));
    }

    @ParameterizedTest
    @EnumSource(DeclineReason.class)
    @DisplayName("API-SIM-17·19 취소 거절은 사유와 함께 옮긴다")
    void translatesDeclined(DeclineReason reason) {
        String body = cancel("CANCEL_DECLINED", "\"" + reason + "\"");
        SIMULATOR.stubFor(post(urlPathEqualTo(CANCELLATIONS)).willReturn(okJson(body)));
        SIMULATOR.stubFor(get(urlPathEqualTo(CANCELLATION)).willReturn(okJson(body)));

        assertThat(simulator.requestCancel(CANCEL_ID, PAYMENT_ID, 2000)).isEqualTo(CardCancelResult.declined(reason));
        assertThat(simulator.findCancel(CANCEL_ID)).isEqualTo(CardCancelResult.declined(reason));
    }

    @ParameterizedTest
    @CsvSource({"null", "'\"UNKNOWN_REASON\"'"})
    @DisplayName("D-PAY-21 거절 사유를 받지 못했거나 모르는 사유여도 거절은 확정된 결과다")
    void keepsDeclinedWithoutReason(String reason) {
        SIMULATOR.stubFor(get(urlPathEqualTo(CANCELLATION)).willReturn(okJson(cancel("CANCEL_DECLINED", reason))));

        assertThat(simulator.findCancel(CANCEL_ID)).isEqualTo(CardCancelResult.declined(null));
    }

    @Test
    @DisplayName("API-SIM-19 취소됨과 취소 기록 없음을 구분한다")
    void findsCancel() {
        SIMULATOR.stubFor(get(urlPathEqualTo(CANCELLATION)).willReturn(okJson(cancel("CANCELED", "null"))));
        assertThat(simulator.findCancel(CANCEL_ID)).isEqualTo(CardCancelResult.CANCELED);

        SIMULATOR.stubFor(get(urlPathEqualTo(CANCELLATION)).willReturn(okJson("""
                {"data":{"refundId":"%s","result":"NOT_FOUND","paymentId":null,"cancelAmount":null,"declineReason":null,
                         "processedAt":null}}
                """.formatted(CANCEL_ID))));
        assertThat(simulator.findCancel(CANCEL_ID)).isEqualTo(CardCancelResult.NOT_FOUND);

        SIMULATOR.verify(
                2, getRequestedFor(urlPathEqualTo(CANCELLATION)).withHeader("X-Internal-Service", equalTo("payment")));
    }

    @ParameterizedTest
    @EnumSource(
            value = ApprovalLookupResult.class,
            names = {"APPROVED", "DECLINED", "NOT_FOUND"})
    @DisplayName("API-SIM-18 승인, 거절, 거래 없음을 구분한다")
    void findsApproval(ApprovalLookupResult expected) {
        SIMULATOR.stubFor(get(urlPathEqualTo(APPROVAL)).willReturn(okJson(approval(expected.name()))));

        assertThat(simulator.findApproval(PAYMENT_ID)).isEqualTo(expected);

        SIMULATOR.verify(
                getRequestedFor(urlPathEqualTo(APPROVAL)).withHeader("X-Internal-Service", equalTo("payment")));
    }

    @ParameterizedTest
    @CsvSource({
        "400,SIM_INVALID_REQUEST",
        "401,SIM_INTERNAL_AUTH_REQUIRED",
        "404,SIM_NOT_FOUND",
        "409,SIM_CANCEL_MISMATCH",
        "500,SIM_INTERNAL_ERROR"
    })
    @DisplayName("API 명세서 3.9 오류 응답은 거절이나 거래 없음이 아니라 결과를 모르는 것이다")
    void doesNotTreatErrorAsResult(int status, String code) {
        SIMULATOR.stubFor(any(anyUrl()).willReturn(jsonResponse("""
                {"code":"%s","message":"오류"}""".formatted(code), status)));

        expectUnknown();
        // 답이 없어도 요청 안에서 다시 부르지 않는다
        SIMULATOR.verify(1, postRequestedFor(urlPathEqualTo(CANCELLATIONS)));
    }

    @ParameterizedTest
    @EnumSource(Fault.class)
    @DisplayName("F-PAY-06 E3, F-PAY-07 E3 연결이 끊기면 결과를 모르는 것으로 본다")
    void handlesNoResponse(Fault fault) {
        SIMULATOR.stubFor(any(anyUrl()).willReturn(aResponse().withFault(fault)));

        expectUnknown();
    }

    @Test
    @DisplayName("API 명세서 3.9 본문이 없거나 계약에 없는 결과도 결과를 모르는 것이다")
    void doesNotTrustBrokenBody() {
        for (String body : List.of("", "{", "{\"data\":null}", "{\"data\":{}}", "{\"data\":{\"result\":\"OK\"}}")) {
            SIMULATOR.stubFor(any(anyUrl()).willReturn(okJson(body)));
            expectUnknown();
        }
        // 취소 요청에는 기록 없음이라는 답이 없다
        SIMULATOR.stubFor(post(urlPathEqualTo(CANCELLATIONS)).willReturn(okJson(cancel("NOT_FOUND", "null"))));
        assertThat(simulator.requestCancel(CANCEL_ID, PAYMENT_ID, 2000)).isEqualTo(CardCancelResult.UNKNOWN);
    }

    private void expectUnknown() {
        assertThat(simulator.requestCancel(CANCEL_ID, PAYMENT_ID, 2000)).isEqualTo(CardCancelResult.UNKNOWN);
        assertThat(simulator.findCancel(CANCEL_ID)).isEqualTo(CardCancelResult.UNKNOWN);
        assertThat(simulator.findApproval(PAYMENT_ID)).isEqualTo(ApprovalLookupResult.UNKNOWN);
    }

    private static String cancel(String result, String declineReason) {
        return """
                {"data":{"refundId":"%s","paymentId":"%s","result":"%s","declineReason":%s,"cancelAmount":2000,
                         "processedAt":"2026-12-19T15:00:00+09:00"}}
                """.formatted(CANCEL_ID, PAYMENT_ID, result, declineReason);
    }

    private static String approval(String result) {
        return """
                {"data":{"paymentId":"%s","result":"%s","amount":5000,"canceledTotal":0,
                         "requestedAt":"2026-12-19T14:00:00+09:00"}}
                """.formatted(PAYMENT_ID, result);
    }
}
