package com.moduta.rental.central.domain.history;

/** 대여의 종료 사유(API 명세서 1.2) */
public enum EndReason {
    /** 반납 */
    RETURNED,
    /** 관리자 반납 보정 */
    ADMIN_RETURN,
    /** 도난 전환 */
    THEFT_CONVERTED,
    /** 대여자의 도난 신고 */
    THEFT_REPORTED,
    /** 관리자 종료 보정 */
    ADMIN_CLOSED
}
