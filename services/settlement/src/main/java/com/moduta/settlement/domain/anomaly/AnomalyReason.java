package com.moduta.settlement.domain.anomaly;

/** 반영하지 않고 격리한 까닭(ERD 3.6) */
public enum AnomalyReason {
    /** 이미 반영한 것과 번호는 같은데 값이 다름 */
    VALUE_MISMATCH,
    /** 금액이 비었거나 두 몫의 합과 다름 */
    INVALID_AMOUNT,
    /** 그 지자체의 정산월이 이미 확정됨 */
    CLOSED_MONTH,
    /** 환불의 결제 번호·지자체·항목 종류가 원 수납과 다름 */
    ORIGIN_MISMATCH,
    /** 누적 카드 취소액이나 마일리지 복구액이 원 금액을 넘음 */
    OVER_LIMIT
}
