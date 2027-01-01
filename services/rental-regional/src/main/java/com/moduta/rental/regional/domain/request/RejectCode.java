package com.moduta.rental.regional.domain.request;

/** 신고와 현장 작업을 반영하지 않은 이유(API-RNT-32~38의 rejectCode). */
public enum RejectCode {
    /** 이 작업의 자전거가 아님 */
    NOT_TASK_BIKE,
    /** 이용 상태가 맞지 않음 */
    STATE_MISMATCH,
    /** 다른 지자체의 자전거나 대여소 */
    OTHER_TENANT,
    /** 다른 지자체의 대여소 */
    STATION_OTHER_TENANT,
    /** 사본에 없는 대여소 */
    STATION_NOT_FOUND,
    /** 운영하지 않는 대여소 */
    STATION_NOT_OPERATING,
    /** 점검이 걸린 자전거 */
    INSPECTION,
    /** 단말 공개키가 없는 자전거 */
    DEVICE_UNLINKED,
    /** 사본에 없는 자전거 */
    BIKE_NOT_REGISTERED,
    /** 정비 완료 뒤의 자전거 버전이 아직 오지 않음 */
    KEY_PENDING,
    /** 요청한 사용 제한을 bike가 아직 반영하지 않음 */
    LIMIT_PENDING,
    /** 정비 중이 아님 */
    NOT_IN_MAINTENANCE
}
