package com.moduta.billing.infra.client.payment;

import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientRequest;
import com.moduta.billing.infra.client.payment.dto.CreatePaymentClientResponse;
import com.moduta.billing.infra.client.payment.dto.RequestRefundClientRequest;
import com.moduta.billing.infra.client.payment.dto.RequestRefundClientResponse;
import com.moduta.common.core.response.ApiResponse;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/** payment의 내부 API. */
public interface PaymentClient {

    /** API-PAY-07. 원 업무 번호가 멱등 키라 헤더를 따로 보내지 않는다. */
    @PostExchange("/internal/payment/payments")
    @Nullable
    ApiResponse<@Nullable CreatePaymentClientResponse> createPayment(@RequestBody CreatePaymentClientRequest request);

    /** API-PAY-08. 환불 사유 번호가 멱등 키라 헤더를 따로 보내지 않는다. */
    @PostExchange("/internal/payment/refunds")
    @Nullable
    ApiResponse<@Nullable RequestRefundClientResponse> requestRefund(@RequestBody RequestRefundClientRequest request);
}
