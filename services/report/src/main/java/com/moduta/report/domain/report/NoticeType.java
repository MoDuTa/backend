package com.moduta.report.domain.report;

/** D-RPT-15·17 신고 하나에 한 번만 보내는 알림 종류. */
public enum NoticeType {
    /** EV-RPT-01 신규 신고 알림 요청 */
    NEW_REPORT,
    /** EV-RPT-03 도난 보류 신고 재알림 요청 */
    THEFT_HOLD_REALERT,
    /** EV-RPT-04 신고 종료 안내 요청 */
    CLOSE_NOTICE
}
