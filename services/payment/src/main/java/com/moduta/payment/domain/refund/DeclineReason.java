package com.moduta.payment.domain.refund;

/** 결제 시뮬레이터가 취소를 거절하며 준 사유(D-PAY-21). 이상 취소도 같은 값을 쓴다. */
public enum DeclineReason {
    /** 승인되지 않았거나 기록이 없는 결제 */
    NOT_APPROVED,
    /** 취소 누계가 승인액을 넘음 */
    OVER_AMOUNT,
    /** 취소 거절 재현 */
    ANOMALY
}
