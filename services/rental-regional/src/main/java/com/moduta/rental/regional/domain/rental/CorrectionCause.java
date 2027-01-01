package com.moduta.rental.regional.domain.rental;

/** 요금을 정정한 원인(ERD 3.5) */
public enum CorrectionCause {
    /** 늦게 온 단말 잠금 기록으로 종료 시각을 앞당김 */
    EVIDENCE_RETURN,
    /** 신고 처리의 반납 보정 */
    REPORT_RETURN,
    /** 신고 처리의 요금 없이 종료 */
    REPORT_NO_CHARGE,
    /** 신고 처리의 종료 후 점검, 늦게 도착한 대여자 도난 신고 */
    REPORT_END
}
