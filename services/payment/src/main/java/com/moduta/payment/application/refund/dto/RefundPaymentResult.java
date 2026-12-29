package com.moduta.payment.application.refund.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** F-PAY-06 결제 환불 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPaymentResult {
    /** 같은 환불 사유 번호의 기존 환불을 돌려주면 false */
    private final boolean isCreated;

    private final RefundResult refund;

    public static RefundPaymentResult created(RefundResult refund) {
        return new RefundPaymentResult(true, refund);
    }

    public static RefundPaymentResult existing(RefundResult refund) {
        return new RefundPaymentResult(false, refund);
    }
}
