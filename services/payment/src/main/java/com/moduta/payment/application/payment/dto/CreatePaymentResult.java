package com.moduta.payment.application.payment.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** F-PAY-05 결제 생성 */
@Getter
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CreatePaymentResult {
    /** 같은 원 업무 번호의 기존 결제를 돌려주면 false */
    private final boolean isCreated;

    private final PaymentResult payment;

    public static CreatePaymentResult created(PaymentResult payment) {
        return new CreatePaymentResult(true, payment);
    }

    public static CreatePaymentResult existing(PaymentResult payment) {
        return new CreatePaymentResult(false, payment);
    }
}
