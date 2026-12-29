package com.moduta.payment.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.me.mapper.MePaymentApiMapperImpl;
import com.moduta.payment.application.payment.CancelPayment;
import com.moduta.payment.application.payment.GetMyPayment;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(MePaymentController.class)
@Import({PaymentConfig.class, MePaymentApiMapperImpl.class})
class MePaymentControllerTest {

    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String PAYMENT = "/me/payment/payments/" + PAYMENT_ID;
    private static final String APPROVALS = PAYMENT + "/approvals";
    private static final String CANCELLATIONS = PAYMENT + "/cancellations";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    RequestPaymentApproval requestPaymentApproval;

    @MockitoBean
    CancelPayment cancelPayment;

    @MockitoBean
    GetMyPayment getMyPayment;

    @Test
    @DisplayName("API-PAY-01 로그인한 회원으로 승인을 요청하고 결과를 명세의 필드로 답한다")
    void approves() throws Exception {
        when(requestPaymentApproval.execute(any()))
                .thenReturn(result("SUCCEEDED")
                        .closedAt(OffsetDateTime.parse("2026-12-19T01:01:12Z"))
                        .build());

        mvc.perform(asCitizen(approve("{\"mileageAmount\":1000,\"mockCard\":\"APPROVE\"}")))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"paymentId":"%s","status":"SUCCEEDED","pendingReason":null,"amount":4000,"cardAmount":3000,
                                 "mileageAmount":1000,"expiresAt":"2026-12-19T10:03:00+09:00",
                                 "closedAt":"2026-12-19T10:01:12+09:00"}}""".formatted(PAYMENT_ID), JsonCompareMode.STRICT));

        ArgumentCaptor<RequestPaymentApprovalCommand> command =
                ArgumentCaptor.forClass(RequestPaymentApprovalCommand.class);
        verify(requestPaymentApproval).execute(command.capture());
        assertThat(command.getValue().getPaymentId()).isEqualTo(PAYMENT_ID);
        assertThat(command.getValue().getUserId()).isEqualTo("U1");
        assertThat(command.getValue().getMileageAmount()).isEqualTo(1000);
        assertThat(command.getValue().getMockCard()).isEqualTo(MockCard.APPROVE);
    }

    @Test
    @DisplayName("F-PAY-01 E2 결제 대기로 남으면 200에 사유를 담는다. 모의 카드는 비울 수 있다")
    void answersPending() throws Exception {
        when(requestPaymentApproval.execute(any()))
                .thenReturn(
                        result("PENDING").pendingReason("MILEAGE_INSUFFICIENT").build());

        mvc.perform(asCitizen(approve("{\"mileageAmount\":4000}")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.pendingReason").value("MILEAGE_INSUFFICIENT"))
                .andExpect(jsonPath("$.data.closedAt").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":null,\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":-1,\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":10.5,\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":\"1000\",\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":2147483648,\"mockCard\":\"APPROVE\"}",
                "{\"mileageAmount\":0,\"mockCard\":\"VISA\"}",
                "{\"mileageAmount\":0,\"mockCard\":0}",
                "{"
            })
    @DisplayName("API-PAY-01 사용액이 없거나 0 이상의 정수가 아니거나, 여섯 값이 아닌 모의 카드면 400")
    void rejectsInvalidApproval(String body) throws Exception {
        rejected(approve(body), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(requestPaymentApproval);
    }

    @ParameterizedTest
    @CsvSource({
        "PAY_MILEAGE_EXCEEDS_AMOUNT,400,마일리지 사용액이 결제 금액보다 큽니다.",
        "PAY_MOCK_CARD_REQUIRED,400,결제할 카드를 골라 주세요.",
        "PAY_PAYMENT_NOT_FOUND,404,결제를 찾을 수 없습니다.",
        "PAY_PAYMENT_EXPIRED,409,결제 시간이 지났습니다. 처음부터 다시 진행해 주세요."
    })
    @DisplayName("F-PAY-01 E1 거절 사유마다 명세의 상태 코드와 문구로 답한다")
    void answersRejection(PaymentErrorCode code, int status, String message) throws Exception {
        when(requestPaymentApproval.execute(any())).thenThrow(new BusinessException(code));

        rejected(approve("{\"mileageAmount\":0,\"mockCard\":\"APPROVE\"}"), status, code.name())
                .andExpect(jsonPath("$.message").value(message));
    }

    @Test
    @DisplayName("API-PAY-02 본문 없이 취소하고 결제 번호, 상태, 종료 시각만 답한다")
    void cancels() throws Exception {
        when(cancelPayment.execute(PAYMENT_ID, "U1"))
                .thenReturn(result("CANCELED")
                        .closedAt(OffsetDateTime.parse("2026-12-19T01:01:30Z"))
                        .build());

        mvc.perform(asCitizen(post(CANCELLATIONS)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"paymentId":"%s","status":"CANCELED","closedAt":"2026-12-19T10:01:30+09:00"}}
                        """.formatted(PAYMENT_ID), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("F-PAY-02 E2 승인 중이면 409와 기다리라는 문구로 답한다")
    void rejectsCancelWhileApproving() throws Exception {
        when(cancelPayment.execute(PAYMENT_ID, "U1"))
                .thenThrow(new BusinessException(PaymentErrorCode.PAY_APPROVAL_IN_PROGRESS));

        rejected(post(CANCELLATIONS), 409, "PAY_APPROVAL_IN_PROGRESS")
                .andExpect(jsonPath("$.message").value("결제를 확인하고 있습니다. 잠시만 기다려 주세요."));
    }

    @Test
    @DisplayName("API-PAY-06 본인 결제의 상태를 명세의 필드로 답한다")
    void getsMine() throws Exception {
        when(getMyPayment.execute(PAYMENT_ID, "U1"))
                .thenReturn(result("APPROVING").build());

        mvc.perform(asCitizen(get(PAYMENT)))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"data":{"paymentId":"%s","status":"APPROVING","amount":4000,"cardAmount":3000,"mileageAmount":1000,
                                 "expiresAt":"2026-12-19T10:03:00+09:00","closedAt":null}}
                        """.formatted(PAYMENT_ID), JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {"P1", "0193d4e7-1da0-4fa4-a501-f4c7b1632001", "0193D4E7-1DA0-7FA4-A501-F4C7B1632001"})
    @DisplayName("API-PAY-01·02·06 결제 번호가 소문자 UUIDv7이 아니면 400")
    void rejectsMalformedPaymentId(String paymentId) throws Exception {
        String path = "/me/payment/payments/" + paymentId;
        rejected(
                post(path + "/approvals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mileageAmount\":0,\"mockCard\":\"APPROVE\"}"),
                400,
                "PAY_INVALID_INPUT");
        rejected(post(path + "/cancellations"), 400, "PAY_INVALID_INPUT");
        rejected(get(path), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(requestPaymentApproval, cancelPayment, getMyPayment);
    }

    private static MyPaymentResult.MyPaymentResultBuilder result(String status) {
        return MyPaymentResult.builder()
                .paymentId(PAYMENT_ID)
                .status(status)
                .amount(4000)
                .cardAmount(3000)
                .mileageAmount(1000)
                .expiresAt(OffsetDateTime.parse("2026-12-19T01:03:00Z"));
    }

    private static MockHttpServletRequestBuilder approve(String body) {
        return post(APPROVALS).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder asCitizen(MockHttpServletRequestBuilder request) {
        return request.with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, "U1"));
    }

    private ResultActions rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        return mvc.perform(asCitizen(request))
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
