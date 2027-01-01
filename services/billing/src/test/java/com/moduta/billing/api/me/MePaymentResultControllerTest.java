package com.moduta.billing.api.me;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.billing.api.me.mapper.MePaymentResultApiMapperImpl;
import com.moduta.billing.application.payment.GetPaymentResult;
import com.moduta.billing.application.payment.dto.GetPaymentResultQuery;
import com.moduta.billing.application.payment.dto.PaymentApplyStatus;
import com.moduta.billing.application.payment.dto.PaymentResult;
import com.moduta.billing.config.BillingConfig;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.web.testing.TrustedRequests;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@WebMvcTest(MePaymentResultController.class)
@Import({BillingConfig.class, MePaymentResultApiMapperImpl.class})
class MePaymentResultControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    GetPaymentResult getPaymentResult;

    @Test
    @DisplayName("API-BIL-10 본인의 번호로 조회하고, 없는 값은 null로 답한다")
    void answers() throws Exception {
        when(getPaymentResult.execute(any()))
                .thenReturn(PaymentResult.builder()
                        .sourceType("PASS_PURCHASE")
                        .sourceId("O1")
                        .applyStatus(PaymentApplyStatus.CHECKING)
                        .productName("30일권")
                        .isRentalRestricted(false)
                        .build());

        perform("orderId=O1").andExpect(status().isOk()).andExpect(content().json("""
                        {"data":{"sourceType":"PASS_PURCHASE","sourceId":"O1","applyStatus":"CHECKING",
                                 "paymentId":null,"productName":"30일권","passId":null,"paidArrearsCount":null,
                                 "isRentalRestricted":false}}""", JsonCompareMode.STRICT));

        ArgumentCaptor<GetPaymentResultQuery> query = ArgumentCaptor.captor();
        verify(getPaymentResult).execute(query.capture());
        assertThat(query.getValue())
                .usingRecursiveComparison()
                .isEqualTo(GetPaymentResultQuery.builder()
                        .userId("U1")
                        .orderId("O1")
                        .build());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "orderId=O1&paymentId=PAY-1",
                "orderId=O1&arrearsPaymentId=Q1",
                "paymentId=PAY-1&orderId=O1&arrearsPaymentId=Q1",
                "orderId=",
                "paymentId=12345678901234567890123456789012345678901"
            })
    @DisplayName("API-BIL-10 세 번호 가운데 하나만 주지 않았거나 형식이 다르면 400이다")
    void rejectsQuery(String query) throws Exception {
        perform(query)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BIL_INVALID_INPUT"));
        verifyNoInteractions(getPaymentResult);
    }

    @Test
    @DisplayName("API-BIL-10 본인의 시도가 아니면 404다")
    void answersNotFound() throws Exception {
        when(getPaymentResult.execute(any())).thenThrow(new BusinessException(BillingErrorCode.BIL_ATTEMPT_NOT_FOUND));

        perform("paymentId=PAY-1")
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BIL_ATTEMPT_NOT_FOUND"));
    }

    private ResultActions perform(String query) throws Exception {
        return mvc.perform(get("/me/billing/payment-results?" + query)
                .with(TrustedRequests.fromGateway().user(UserRole.CITIZEN, "U1")));
    }
}
