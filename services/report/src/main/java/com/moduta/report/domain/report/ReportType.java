package com.moduta.report.domain.report;

/** R-RPT-02 시민 신고 유형 4종. */
public enum ReportType {
    /** 이용·반납 문제 */
    USAGE_RETURN,
    /** 고장 */
    BREAKDOWN,
    /** 분실(도난 포함) */
    LOSS,
    /** 기타 문의 */
    INQUIRY
}
