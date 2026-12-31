package com.moduta.billing.infra.client.payment.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-08 환불 요청. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RequestRefundClientRequest {
    private final String refundReasonId;
    private final String paymentId;
    private final String paymentItemId;
    private final int amount;
}
