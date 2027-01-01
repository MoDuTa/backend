package com.moduta.rental.regional.domain.request;

/** 번호를 붙여 온 요청의 종류(ERD 3.21). 구현한 요청부터 둔다. */
public enum ExternalRequestType {
    /** 고장 신고 */
    BREAKDOWN,
    /** 미발견 */
    NOT_FOUND,
    /** 위치 정정 */
    LOCATION_FIX,
    /** 수거, 회수, 거치, 센터 상차·하차 스캔 */
    SCAN,
    /** 정비센터 입고 */
    INBOUND,
    /** 회수 실패 신고 */
    RECOVERY_FAIL,
    /** 작업 중 고장 발견 */
    FIELD_FAULT,
    /** 센터 정비 완료 */
    REPAIR_DONE
}
