package com.moduta.report.domain.report;

/** 기능명세서 0.3 신고 상태. */
public enum ReportStatus {
    /** 접수 */
    RECEIVED,
    /** 처리 중 */
    IN_PROGRESS,
    /** 종료 */
    CLOSED;

    public boolean isOpen() {
        return this == RECEIVED || this == IN_PROGRESS;
    }
}
