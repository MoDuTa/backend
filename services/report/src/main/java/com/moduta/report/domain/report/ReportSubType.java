package com.moduta.report.domain.report;

/** R-RPT-02·D-RPT-07 신고 세부 구분. 이용·반납 문제와 고장에만 사용한다. */
public enum ReportSubType {
    /** 반납 문제 발생(반납 확인 실패) */
    RETURN_ISSUE(ReportType.USAGE_RETURN),
    /** 잠금 해제 실패 */
    UNLOCK_FAIL(ReportType.USAGE_RETURN),
    /** 브레이크 */
    BRAKE(ReportType.BREAKDOWN),
    /** 페달 */
    PEDAL(ReportType.BREAKDOWN),
    /** 잠금장치 */
    LOCK(ReportType.BREAKDOWN),
    /** 기타 고장 */
    OTHER(ReportType.BREAKDOWN);

    private final ReportType parentType;

    ReportSubType(ReportType parentType) {
        this.parentType = parentType;
    }

    public boolean belongsTo(ReportType type) {
        return this.parentType == type;
    }
}
