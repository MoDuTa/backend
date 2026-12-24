package com.moduta.report.domain.report;

/** F-RPT-01 잠금 해제 실패의 대상 구분. */
public enum UnlockTarget {
    /** 대여 시작 때의 해제 실패 */
    RENT_REQUEST,
    /** 임시잠금 해제 실패 */
    TEMP_LOCK
}
