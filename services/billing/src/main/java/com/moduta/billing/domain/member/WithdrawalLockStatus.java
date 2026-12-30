package com.moduta.billing.domain.member;

/** 탈퇴 잠금의 상태(ERD 3.2) */
public enum WithdrawalLockStatus {
    /** 탈퇴 처리 중. 새 구매와 대여를 막는다 */
    PROCESSING,
    CANCELED,
    /** 탈퇴 확정. 늦게 온 새 구매와 대여를 계속 막는다 */
    CONFIRMED,
    /** 더 늦은 탈퇴 요청이 와서 끝남 */
    REPLACED
}
