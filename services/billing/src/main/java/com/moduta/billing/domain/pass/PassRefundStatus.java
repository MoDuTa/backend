package com.moduta.billing.domain.pass;

/** 이용권 환불의 처리 상태(ERD 3.6) */
public enum PassRefundStatus {
    /** 환불 확인 중 */
    CHECKING,
    COMPLETED,
    REJECTED
}
