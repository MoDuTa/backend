package com.moduta.billing.application.pass.dto;

/** 끝난 결제의 결과(EV-PAY-01 status) */
public enum PaymentOutcome {
    SUCCEEDED,
    FAILED,
    /** 시민이 결제 화면에서 취소함 */
    CANCELED,
    EXPIRED
}
