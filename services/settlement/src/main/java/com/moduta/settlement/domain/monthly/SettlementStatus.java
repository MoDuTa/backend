package com.moduta.settlement.domain.monthly;

/** 월 정산의 상태(기능명세서 0.3). 확정한 달은 다시 바뀌지 않는다. */
public enum SettlementStatus {
    /** 집계 중 */
    OPEN,
    /** 보류 */
    HOLD,
    /** 확정 */
    CLOSED
}
