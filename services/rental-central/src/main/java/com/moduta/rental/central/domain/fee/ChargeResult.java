package com.moduta.rental.central.domain.fee;

/** billing의 요금 처리 결과(EV-BIL-01) */
public enum ChargeResult {
    /** 반영 완료 */
    APPLIED,
    /** 최종 거절 */
    REJECTED
}
