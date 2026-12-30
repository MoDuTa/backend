package com.moduta.billing.domain.arrears;

/** 미납 결제 요청이 성립하지 않고 끝난 사유(D-BIL-57) */
public enum ArrearsPaymentEndReason {
    /** 결제 생성이 명시적으로 거절됨 */
    PAYMENT_CREATE_REJECTED,
    /** 결제 실패·취소·만료 */
    PAYMENT_NOT_COMPLETED
}
