package com.moduta.rental.regional.domain.report;

/** 관리자가 고른 신고 처리 방식(D-RNT-31) */
public enum Resolution {
    /** 반납 보정 */
    RETURN_FIX,
    /** 요금 없이 종료 */
    NO_CHARGE_END,
    /** 종료 후 점검 */
    END_AND_CHECK,
    /** 보정 없이 종료 */
    NO_FIX
}
