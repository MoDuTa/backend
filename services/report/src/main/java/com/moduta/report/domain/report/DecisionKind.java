package com.moduta.report.domain.report;

/** R-RPT-03 처리 결정 종류. */
public enum DecisionKind {
    /** 회수 필요 */
    RECOVERY_NEEDED,
    /** 이용·반납 보정 연계 */
    CORRECTION,
    /** 대여소 현장 확인 */
    SITE_CHECK,
    /** 답변 완료 */
    ANSWERED,
    /** 이상 없음 */
    NO_ISSUE
}
