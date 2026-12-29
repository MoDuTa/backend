package com.moduta.payment.application.refund.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-06 결제 환불 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPaymentCommand {
    private final String refundReasonId;
    private final String paymentId;
    private final String paymentItemId;
    private final int amount;
}
