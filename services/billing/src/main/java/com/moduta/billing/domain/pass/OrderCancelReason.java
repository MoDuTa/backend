package com.moduta.billing.domain.pass;

/** 구매 주문을 취소한 사유(D-BIL-57) */
public enum OrderCancelReason {
    /** 결제 생성이 명시적으로 거절됨 */
    PAYMENT_CREATE_REJECTED,
    /** 결제 실패·취소·만료 */
    PAYMENT_NOT_COMPLETED
}
