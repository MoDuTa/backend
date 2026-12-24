package com.moduta.report.domain.report;

/** F-RPT-03 rental F-RNT-07에 전달할 처리 방식. */
public enum HandlingMethod {
    /** 반납 보정 */
    RETURN_CORRECTION,
    /** 요금 없이 종료 */
    END_NO_CHARGE,
    /** 종료 후 점검 */
    END_AND_INSPECT,
    /** 보정 없이 종료(이용·반납 문제 이상 없음) */
    CLOSE_ONLY
}
