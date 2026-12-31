package com.moduta.billing.domain.succession;

/** 승계 요청을 어떻게 끝냈는지(ERD 3.7) */
public enum SuccessionOutcome {
    /** 저장 번호와 최초 발급 상태를 남겼다 */
    STORED,
    /** 탈퇴 처리 중이라 저장하지 않았다. 다시 오면 새로 판정한다 */
    WITHDRAWING,
    /** 탈퇴가 확정돼 최종 거절했다 */
    REJECTED,
    /** 조건 오류로 이 건만 보류했다 */
    HELD
}
