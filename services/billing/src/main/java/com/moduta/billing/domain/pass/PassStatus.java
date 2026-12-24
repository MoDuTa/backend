package com.moduta.billing.domain.pass;

/** 이용권의 저장 상태(ERD 3장 pass). 만료는 저장하지 않고 만료 시각으로 판정한다. */
public enum PassStatus {
    ISSUED,
    REFUNDING,
    REFUNDED,
    /** 탈퇴로 소멸 */
    VOID
}
