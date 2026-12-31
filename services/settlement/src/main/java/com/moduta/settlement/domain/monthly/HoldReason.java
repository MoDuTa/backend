package com.moduta.settlement.domain.monthly;

/** 확정하지 못하고 보류한 까닭(ERD 3.1) */
public enum HoldReason {
    /** 빠진 항목을 채우고 남은 대기 환불을 더해도 payment 합계와 다름 */
    MISMATCH,
    /** 원 수납을 찾지 못한 대기 환불만 남음(D-SET-23) */
    PENDING_REFUND,
    /** payment가 그 지자체의 월 합계나 항목 목록에 답하지 않음 */
    NO_RESPONSE,
    /** payment에서 거래가 있는 지자체 목록을 받지 못함 */
    NO_TENANT_LIST
}
