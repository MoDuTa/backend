package com.moduta.payment.api.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.service.ServiceModule;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.internal.mapper.InternalRefundApiMapperImpl;
import com.moduta.payment.application.refund.RefundPayment;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentResult;
import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(InternalRefundController.class)
@Import({PaymentConfig.class, InternalRefundApiMapperImpl.class})
class InternalRefundControllerTest {

    /** API 명세서 3.2의 요청 예시 */
    private static final String REFUND = """
            {"refundReasonId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020",\
            "paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001",\
            "paymentItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003","amount":1000}""";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    RefundPayment refundPayment;

    @Test
    @DisplayName("API-PAY-08 새로 접수하면 201과 명세의 필드로 답한다. 시각은 한국 시간이고 모르는 값은 null이다")
    void accepts() throws Exception {
        when(refundPayment.execute(any()))
                .thenReturn(RefundPaymentResult.created(
                        refund().status("PROCESSING").build()));

        mvc.perform(fromBilling(REFUND))
                .andExpect(status().isCreated())
                .andExpect(content().json("""
                        {"data":{"refundId":"0193d4e7-1da0-7fa4-a501-f4c7b1632004",
                                 "refundReasonId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020",
                                 "paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001",
                                 "paymentItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003",
                                 "amount":1000,"cardCancelAmount":700,"mileageRestoreAmount":300,"status":"PROCESSING",
                                 "failReason":null,"declineReason":null,"acceptedAt":"2026-12-05T09:00:00+09:00",
                                 "completedAt":null}}
                        """, JsonCompareMode.STRICT));

        ArgumentCaptor<RefundPaymentCommand> command = ArgumentCaptor.captor();
        verify(refundPayment).execute(command.capture());
        assertThat(command.getValue().getRefundReasonId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632020");
        assertThat(command.getValue().getPaymentId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632001");
        assertThat(command.getValue().getPaymentItemId()).isEqualTo("0193d4e7-1da0-7fa4-a501-f4c7b1632003");
        assertThat(command.getValue().getAmount()).isEqualTo(1000);
    }

    @Test
    @DisplayName("API-PAY-08 같은 환불 사유 번호의 기존 환불이면 200과 지금 상태로 답한다")
    void answersExisting() throws Exception {
        when(refundPayment.execute(any()))
                .thenReturn(
                        RefundPaymentResult.existing(refund().status("FAILED")
                                .failReason("CANCEL_DECLINED")
                                .declineReason("ANOMALY")
                                .build()),
                        RefundPaymentResult.existing(refund().status("COMPLETED")
                                .completedAt(OffsetDateTime.parse("2026-12-05T00:00:02Z"))
                                .build()));

        mvc.perform(fromBilling(REFUND))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("FAILED"))
                .andExpect(jsonPath("$.data.failReason").value("CANCEL_DECLINED"))
                .andExpect(jsonPath("$.data.declineReason").value("ANOMALY"));
        mvc.perform(fromBilling(REFUND))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("COMPLETED"))
                .andExpect(jsonPath("$.data.completedAt").value("2026-12-05T09:00:02+09:00"));
    }

    @ParameterizedTest
    @ValueSource(ints = {41, 80})
    @DisplayName("API-PAY-08 환불 사유 번호는 80자까지 받는다. 차액 환불의 번호는 UUID가 아니다")
    void acceptsLongReasonId(int length) throws Exception {
        when(refundPayment.execute(any()))
                .thenReturn(RefundPaymentResult.created(
                        refund().status("PROCESSING").build()));

        mvc.perform(fromBilling(REFUND.replace("0193d4e7-1da0-7fa4-a501-f4c7b1632020", "R".repeat(length))))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632020\"|null",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632020\"|\" \"",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632020\"|7",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632001\"|null",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632001\"|\"P1\"",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632003\"|null",
                "\"0193d4e7-1da0-7fa4-a501-f4c7b1632003\"|\"I1\"",
                "1000|null",
                "1000|0",
                "1000|-1",
                "1000|1000.5",
                "1000|\"1000\"",
                "1000|2147483648"
            })
    @DisplayName("API-PAY-08 필수값이 없거나 형식이 틀리거나 환불 금액이 0원 이하면 400")
    void rejectsInvalid(String valid, String invalid) throws Exception {
        assertThat(REFUND).contains(valid);

        rejected(fromBilling(REFUND.replace(valid, invalid)), 400, "PAY_INVALID_INPUT");
        verifyNoInteractions(refundPayment);
    }

    @Test
    @DisplayName("API-PAY-08 환불 사유 번호가 80자를 넘으면 400")
    void rejectsTooLongReasonId() throws Exception {
        rejected(
                fromBilling(REFUND.replace("0193d4e7-1da0-7fa4-a501-f4c7b1632020", "R".repeat(81))),
                400,
                "PAY_INVALID_INPUT");
        verifyNoInteractions(refundPayment);
    }

    @ParameterizedTest
    @CsvSource({
        "PAY_PAYMENT_NOT_FOUND,404",
        "PAY_PAYMENT_ITEM_NOT_FOUND,404",
        "PAY_PAYMENT_NOT_SUCCEEDED,409",
        "PAY_REFUND_EXCEEDS_BALANCE,409",
        "PAY_REFUND_REASON_CONFLICT,409"
    })
    @DisplayName("F-PAY-06 E1 거절 사유마다 명세의 상태 코드로 답한다")
    void answersRejection(PaymentErrorCode code, int status) throws Exception {
        when(refundPayment.execute(any())).thenThrow(new BusinessException(code));

        rejected(fromBilling(REFUND), status, code.name());
    }

    @ParameterizedTest
    @EnumSource(
            value = ServiceModule.class,
            names = {"GATEWAY", "MILEAGE", "SETTLEMENT"})
    @DisplayName("API-PAY-08 billing이 아닌 호출자는 403, 내부 토큰이 없으면 401")
    void rejectsOtherCallers(ServiceModule caller) throws Exception {
        rejected(request(REFUND).with(TrustedRequests.fromService(caller)), 403, "PAY_INTERNAL_FORBIDDEN");
        rejected(request(REFUND), 401, "PAY_INTERNAL_AUTH_REQUIRED");
        verifyNoInteractions(refundPayment);
    }

    private static RefundResult.RefundResultBuilder refund() {
        return RefundResult.builder()
                .refundId("0193d4e7-1da0-7fa4-a501-f4c7b1632004")
                .refundReasonId("0193d4e7-1da0-7fa4-a501-f4c7b1632020")
                .paymentId("0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                .paymentItemId("0193d4e7-1da0-7fa4-a501-f4c7b1632003")
                .tenantId("001")
                .userId("0193d4e7-1da0-7fa4-a501-f4c7b1632005")
                .amount(1000)
                .cardCancelAmount(700)
                .mileageRestoreAmount(300)
                .acceptedAt(OffsetDateTime.parse("2026-12-05T00:00:00Z"));
    }

    private static MockHttpServletRequestBuilder fromBilling(String body) {
        return request(body).with(TrustedRequests.fromService(ServiceModule.BILLING));
    }

    private static MockHttpServletRequestBuilder request(String body) {
        return post("/internal/payment/refunds")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private void rejected(MockHttpServletRequestBuilder request, int status, String code) throws Exception {
        mvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.code").value(code));
    }
}
