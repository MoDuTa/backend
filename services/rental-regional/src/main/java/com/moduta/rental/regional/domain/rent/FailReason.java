package com.moduta.rental.regional.domain.rent;

/** 대여 요청이 실패한 사유(ERD 3.2). */
public enum FailReason {
    /** 중앙 rental이 자리 잡기를 거절함 */
    SLOT_REJECTED,
    /** billing이 이용권 사용 표시를 거절함 */
    PASS_REJECTED,
    /** 중앙 rental이나 billing이 제한 시간 안에 답하지 않음 */
    CALL_TIMEOUT,
    /** 단말이 허가값을 실행하지 않음 */
    NOT_EXECUTED,
    /** 허가값 없이 시도 마감이 지남 */
    NO_PERMIT,
    /** 관리자가 실패로 정함 */
    ADMIN_FAILED
}
