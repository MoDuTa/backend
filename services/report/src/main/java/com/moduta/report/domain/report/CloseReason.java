package com.moduta.report.domain.report;

/** 기능명세서 0.3·D-RPT-04·15 신고 종료 사유. */
public enum CloseReason {
    /** 관리자 종결 */
    ADMIN,
    /** 미등록 고장 신고 마감 */
    UNREGISTERED_BIKE,
    /** 그 밖의 rental 접수 거절 */
    INTAKE_REJECTED,
    /** 정비센터 입고 완료(EV-FOP-02) */
    INTAKE_DONE,
    /** 장기 미회수(EV-RNT-04) */
    LONG_UNRECOVERED,
    /** 고장 신고 사유 해제(EV-BIK-03) */
    BREAKDOWN_CLEARED
}
