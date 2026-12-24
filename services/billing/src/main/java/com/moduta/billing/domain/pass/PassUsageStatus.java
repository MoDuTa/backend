package com.moduta.billing.domain.pass;

/** 이용권 사용 기록의 상태(ERD 3장 pass_usage) */
public enum PassUsageStatus {
    /** 대여 직전 사용 표시 */
    MARKED,
    /** 대여 확정 */
    USED,
    RELEASED,
    /** 요금 없이 종료해 횟수에서 빠짐 */
    INVALID
}
