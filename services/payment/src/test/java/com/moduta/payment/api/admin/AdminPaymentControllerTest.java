package com.moduta.payment.api.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.payment.api.admin.mapper.AdminPaymentApiMapperImpl;
import com.moduta.payment.application.payment.ListTenantPayments;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.application.refund.ListTenantRefunds;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.config.PaymentConfig;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.payment.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(AdminPaymentController.class)
@Import({PaymentConfig.class, AdminPaymentApiMapperImpl.class})
class AdminPaymentControllerTest {

    private static final String PAYMENTS = "/admin/payment/payments";
    private static final String REFUNDS = "/admin/payment/refunds";
    private static final String PERIOD = "?from=2026-12-01&to=2026-12-19";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ListTenantPayments listTenantPayments;

    @MockitoBean
    ListTenantRefunds listTenantRefunds;

    @Test
    @DisplayName("API-PAY-04 명세의 필드로 답하고 시각은 한국 시간대로 준다")
    void listsPayments() throws Exception {
        when(listTenantPayments.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(
                                payment("P2", "PENDING", null),
                                payment("P1", "SUCCEEDED", OffsetDateTime.parse("2026-12-01T01:01:12Z"))),
                        "다음",
                        20));

        send(PAYMENTS + PERIOD).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":[
                          {"paymentId":"P2","userId":"U1","sourceType":"PASS_PURCHASE","itemType":"PASS","itemCount":1,
                           "amount":3000,"cardAmount":2100,"mileageAmount":900,"status":"PENDING","isMock":true,
                           "createdAt":"2026-12-01T10:00:00+09:00","closedAt":null},
                          {"paymentId":"P1","userId":"U1","sourceType":"PASS_PURCHASE","itemType":"PASS","itemCount":1,
                           "amount":3000,"cardAmount":2100,"mileageAmount":900,"status":"SUCCEEDED","isMock":true,
                           "createdAt":"2026-12-01T10:00:00+09:00","closedAt":"2026-12-01T10:01:12+09:00"}],
                         "page":{"nextCursor":"다음","size":20}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("R-PAY-05 요청에 다른 지자체 번호를 넣어도 관리자의 소속 지자체만 조회한다")
    void usesOwnTenant() throws Exception {
        when(listTenantPayments.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 50));
        when(listTenantRefunds.execute(any())).thenReturn(new PageSlice<>(List.of(), null, 50));

        send(PAYMENTS + PERIOD + "&tenantId=002&status=SUCCEEDED&sourceType=ARREARS_PAYMENT&cursor=C1&size=50")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.page.nextCursor").isEmpty());
        send(REFUNDS + PERIOD + "&tenantId=002&cursor=C2&size=50").andExpect(status().isOk());

        ArgumentCaptor<ListTenantPaymentsCommand> payments = ArgumentCaptor.forClass(ListTenantPaymentsCommand.class);
        verify(listTenantPayments).execute(payments.capture());
        assertThat(payments.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListTenantPaymentsCommand.builder()
                        .tenantId("001")
                        .from("2026-12-01")
                        .to("2026-12-19")
                        .status(PaymentStatus.SUCCEEDED)
                        .sourceType(SourceType.ARREARS_PAYMENT)
                        .cursor("C1")
                        .size(50)
                        .build());
        ArgumentCaptor<ListTenantRefundsCommand> refunds = ArgumentCaptor.forClass(ListTenantRefundsCommand.class);
        verify(listTenantRefunds).execute(refunds.capture());
        assertThat(refunds.getValue())
                .usingRecursiveComparison()
                .isEqualTo(ListTenantRefundsCommand.builder()
                        .tenantId("001")
                        .from("2026-12-01")
                        .to("2026-12-19")
                        .cursor("C2")
                        .size(50)
                        .build());
    }

    @Test
    @DisplayName("API-PAY-05 명세의 필드로 답하고, 끝나지 않은 환불의 완료 시각은 null이다")
    void listsRefunds() throws Exception {
        when(listTenantRefunds.execute(any()))
                .thenReturn(new PageSlice<>(
                        List.of(TenantRefundResult.builder()
                                .refundId("R1")
                                .paymentId("P1")
                                .paymentItemId("I1")
                                .amount(1000)
                                .cardCancelAmount(700)
                                .mileageRestoreAmount(300)
                                .status("PROCESSING")
                                .isMock(true)
                                .acceptedAt(OffsetDateTime.parse("2026-12-05T00:00:00Z"))
                                .build()),
                        null,
                        20));

        send(REFUNDS + PERIOD).andExpect(status().isOk()).andExpect(content().json("""
                        {"data":[{"refundId":"R1","paymentId":"P1","paymentItemId":"I1","amount":1000,
                                  "cardCancelAmount":700,"mileageRestoreAmount":300,"status":"PROCESSING","isMock":true,
                                  "acceptedAt":"2026-12-05T09:00:00+09:00","completedAt":null}],
                         "page":{"nextCursor":null,"size":20}}
                        """, JsonCompareMode.STRICT));
    }

    @ParameterizedTest
    @ValueSource(strings = {PAYMENTS, REFUNDS})
    @DisplayName("API-PAY-04·05 기간이 빠진 요청은 입력 오류가 아니라 기간 오류로 답한다")
    void answersMissingPeriod(String path) throws Exception {
        BusinessException rejection = new BusinessException(PaymentErrorCode.PAY_PERIOD_INVALID);
        when(listTenantPayments.execute(any())).thenThrow(rejection);
        when(listTenantRefunds.execute(any())).thenThrow(rejection);

        rejected(path, "PAY_PERIOD_INVALID");
    }

    @ParameterizedTest
    @CsvSource({
        PAYMENTS + ", status=DONE",
        PAYMENTS + ", sourceType=RENTAL",
        PAYMENTS + ", size=0",
        PAYMENTS + ", size=101",
        PAYMENTS + ", size=a",
        REFUNDS + ", size=0",
        REFUNDS + ", size=101"
    })
    @DisplayName("API-PAY-04·05 허용하지 않는 조건과 범위 밖의 건수를 거절한다")
    void rejectsInvalidInput(String path, String condition) throws Exception {
        rejected(path + PERIOD + "&" + condition, "PAY_INVALID_INPUT");
        verifyNoInteractions(listTenantPayments, listTenantRefunds);
    }

    @ParameterizedTest
    @ValueSource(strings = {PAYMENTS, REFUNDS})
    @DisplayName("R-PAY-05 소속 지자체가 없는 요청에는 아무 거래도 답하지 않는다")
    void stopsWithoutTenant(String path) throws Exception {
        mvc.perform(get(path + PERIOD).with(TrustedRequests.fromGateway().user(UserRole.TENANT_MASTER, "A1")))
                .andExpect(status().isInternalServerError());
        verifyNoInteractions(listTenantPayments, listTenantRefunds);
    }

    private static TenantPaymentResult payment(String paymentId, String status, OffsetDateTime closedAt) {
        return TenantPaymentResult.builder()
                .paymentId(paymentId)
                .userId("U1")
                .sourceType("PASS_PURCHASE")
                .itemType("PASS")
                .itemCount(1)
                .amount(3000)
                .cardAmount(2100)
                .mileageAmount(900)
                .status(status)
                .isMock(true)
                .createdAt(OffsetDateTime.parse("2026-12-01T01:00:00Z"))
                .closedAt(closedAt)
                .build();
    }

    private ResultActions send(String uri) throws Exception {
        return mvc.perform(get(uri).with(TrustedRequests.fromGateway()
                .user(UserRole.TENANT_GENERAL, "A1")
                .userTenant(TestNumbers.SEOUL)));
    }

    private void rejected(String uri, String code) throws Exception {
        send(uri)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(code));
    }
}
