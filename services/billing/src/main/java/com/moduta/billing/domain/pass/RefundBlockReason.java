package com.moduta.billing.domain.pass;

/** 이용권을 환불할 수 없는 사유(API-BIL-03 refundBlockReason) */
public enum RefundBlockReason {
    /** 승계 이용권. 기존 운영기관에 문의한다 */
    SUCCESSION_PASS,
    /** 환불 중이거나 환불·소멸됨 */
    NOT_ISSUED,
    EXPIRED,
    FREE_PASS,
    WITHDRAWAL_IN_PROGRESS,
    /** 진행 중 대여나 해제 대기 */
    IN_USE,
    /** 쓰기 시작했는데 부분환불을 하지 않는 지자체 */
    NO_PARTIAL_REFUND,
    /** 쓰지 않았지만 신청 기한이 지남 */
    WINDOW_PASSED,
    /** 계산한 금액이 0원 */
    ZERO_AMOUNT
}
