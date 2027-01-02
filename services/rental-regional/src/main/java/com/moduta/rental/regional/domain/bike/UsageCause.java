package com.moduta.rental.regional.domain.bike;

/** 이용 상태가 바뀐 계기(API-RNT-16의 causeType). 구현한 기능이 남기는 값부터 둔다. */
public enum UsageCause {
    /** 승인(선점) */
    RENT_APPROVED,
    /** 대여 확정 */
    RENT_CONFIRMED,
    /** 실패 확정 */
    RENT_FAILED,
    /** 실패 뒤 늦은 열림 */
    LATE_OPEN,
    /** 반납 불가 */
    TEMP_LOCKED,
    /** 임시잠금 해제 */
    TEMP_UNLOCKED,
    /** 반납 */
    RETURNED,
    /** 관리자 보정 */
    ADMIN_FIX,
    /** 수거 */
    COLLECT,
    /** 회수 */
    RECOVER,
    /** 거치 */
    DOCK,
    /** 센터 상차 */
    CENTER_LOAD,
    /** 센터 하차 */
    CENTER_UNLOAD,
    /** 정비센터 입고 */
    CENTER_INTAKE,
    /** 도난 전환 */
    THEFT_CONVERTED,
    /** 대여자 도난 신고 */
    THEFT_REPORTED,
    /** 발견 처리 */
    FOUND,
    /** 자동 발견 */
    AUTO_FOUND,
    /** 신호 복구 */
    SIGNAL_RESTORED,
    /** 자동 분실 */
    AUTO_LOST,
    /** 미발견 */
    NOT_FOUND,
    /** 위치 정정 */
    LOCATION_FIX,
    /** 회수 실패 신고 */
    RECOVERY_FAIL,
    /** 센터 정비 완료 */
    REPAIR_DONE
}
