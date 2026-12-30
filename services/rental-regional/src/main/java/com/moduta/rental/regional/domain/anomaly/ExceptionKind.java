package com.moduta.rental.regional.domain.anomaly;

/** 관리자 예외 목록에 올리는 것(API-RNT-18의 kind) */
public enum ExceptionKind {
    /** 관리자에게 이관된 대여 요청 */
    ESCALATED_REQUEST,
    /** 이상 건 */
    ANOMALY
}
