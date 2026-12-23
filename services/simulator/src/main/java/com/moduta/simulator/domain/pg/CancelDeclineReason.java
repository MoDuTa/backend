package com.moduta.simulator.domain.pg;

/** 취소 거절의 이유(F-SIM-12 E1, R-SIM-06). */
public enum CancelDeclineReason {
    /** 승인되지 않았거나 기록이 없는 결제 */
    NOT_APPROVED,
    /** 취소 누계가 승인액을 넘음 */
    OVER_AMOUNT,
    /** 취소 거절 재현 */
    ANOMALY
}
