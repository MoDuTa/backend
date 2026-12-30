package com.moduta.rental.regional.domain.anomaly;

/** 이상 건의 종류(ERD 3.22). 구현한 기능이 남기는 종류부터 둔다. */
public enum AnomalyType {
    /** 무단 열림 */
    UNAUTHORIZED_OPEN,
    /** 실패로 정하거나 자리를 비운 뒤의 열림 */
    OPEN_AFTER_FAIL,
    /** 열림 센서 오류 */
    SENSOR_ERROR,
    /** 서명 불일치 */
    BAD_SIGNATURE,
    /** 소속 오류 */
    NOT_OWNED,
    /** 회수 실패 */
    RECOVERY_FAIL
}
