package com.moduta.billing.domain.succession;

/** 저장한 승계 이용권의 발급 상태(ERD 3.7) */
public enum SuccessionState {
    ISSUED,
    /** 승계 대기 */
    WAITING,
    /** 만료 미발급. 받을 때 이미 만료·취소·환불됐다 */
    EXPIRED,
    /** 승계 대기 중에 원래 만료 시각이 지났다 */
    LAPSED,
    /** 승계 대기 중에 탈퇴가 확정됐다 */
    VOID
}
