package com.moduta.rental.regional.domain.rent;

/** 대여 요청을 확정하거나 실패로 정한 근거(ERD 3.2). */
public enum DecisionBasis {
    /** 열림 증거 */
    UNLOCK_EVIDENCE,
    /** 미실행 증명 */
    NOT_EXECUTED,
    /** 해제 실행 기록이 없는 상태 보고 */
    LTE_REPORT,
    /** 허가값을 주기 전의 확인 */
    PRECHECK,
    /** 허가값 없이 시도 마감이 지남 */
    NO_PERMIT,
    /** 관리자 처리 */
    ADMIN,
    /** 실패로 정하거나 자리를 비운 뒤의 열림 증거 */
    LATE_EVIDENCE
}
