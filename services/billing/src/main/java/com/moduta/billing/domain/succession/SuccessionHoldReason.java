package com.moduta.billing.domain.succession;

/** 관리자가 확인하도록 보류한 사유(F-BIL-23 E3) */
public enum SuccessionHoldReason {
    /** 1회 이용 시간이나 유효기간이 없거나 0 이하 */
    INVALID_TERMS,
    /** 같은 원 이용권이 다른 회원에게 이미 승계됨 */
    OWNED_BY_OTHER,
    /** 횟수 제한처럼 billing에 없는 조건이 붙음(D-BIL-34) */
    UNSUPPORTED_CONDITION
}
