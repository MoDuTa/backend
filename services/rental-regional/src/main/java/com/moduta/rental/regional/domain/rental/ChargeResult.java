package com.moduta.rental.regional.domain.rental;

/** billing의 요금 처리 결과(EV-BIL-01). {@code rental_fee.billing_result}에 그대로 저장한다. */
public enum ChargeResult {
    /** 반영 완료 */
    APPLIED,
    /** 최종 거절 */
    REJECTED
}
