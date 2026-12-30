package com.moduta.billing.domain.charge;

/** 받은 확정 차수의 처리 결과(ERD 3.10) */
public enum ChargeRevisionResult {
    APPLIED,
    /** 최종 거절 */
    REJECTED,
    /** 미납 결제가 끝나면 반영하려고 보관한 정정 */
    HELD,
    /** 보관 중에 더 큰 차수가 와서 반영하지 않고 끝냄 */
    SUPERSEDED
}
