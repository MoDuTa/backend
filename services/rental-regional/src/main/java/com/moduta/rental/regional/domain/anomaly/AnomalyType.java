package com.moduta.rental.regional.domain.anomaly;

/** 이상 건의 종류(ERD 3.22) */
public enum AnomalyType {
    /** 무단 열림 */
    UNAUTHORIZED_OPEN,
    /** 서명 불일치 */
    BAD_SIGNATURE,
    /** 소속 오류 */
    NOT_OWNED,
    /** 실패로 정하거나 자리를 비운 뒤의 열림 */
    OPEN_AFTER_FAIL,
    /** 열림 센서 오류 */
    SENSOR_ERROR,
    /** GPS 거리 초과 */
    GPS_TOO_FAR,
    /** GPS 부족 */
    GPS_SHORT,
    /** 설치되지 않은 비콘 */
    BEACON_NOT_INSTALLED,
    /** 단말 비콘 인식 이상 */
    BEACON_SCAN_FAULT,
    /** 종료된 대여의 임시잠금 해제 */
    UNLOCK_AFTER_END,
    /** 종료된 대여의 잠금 */
    LOCK_AFTER_END,
    /** 자동 발견 */
    AUTO_FOUND,
    /** 시각 추정 차이 */
    TIME_GAP,
    /** 요금 반영 지연 */
    FEE_DELAY,
    /** 요금 정정 최종 거절 */
    FEE_REJECTED,
    /** 재고 수량 어긋남 */
    STOCK_MISMATCH,
    /** 서명 불일치 반복 보고 */
    SIGNATURE_REPEAT,
    /** LTE 음영 의심 */
    LTE_SHADOW,
    /** 비콘 이상 의심 */
    BEACON_SUSPECT,
    /** 다른 지자체 대여소에서 발견 */
    FOUND_OTHER_TENANT,
    /** 요금 항목 없음. 관련 번호가 대여 번호다 */
    NO_FEE_ITEMS,
    /** 모르는 대여 번호 */
    UNKNOWN_RENTAL,
    /** 회수 실패 */
    RECOVERY_FAIL
}
