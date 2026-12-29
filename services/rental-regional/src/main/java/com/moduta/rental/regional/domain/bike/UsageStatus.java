package com.moduta.rental.regional.domain.bike;

/** 자전거 이용 상태(ERD 3.11). */
public enum UsageStatus {
    /** 미배치 */
    UNPLACED,
    /** 대기 */
    IDLE,
    /** 대여 처리 중 */
    RENT_PENDING,
    /** 대여 중 */
    RIDING,
    /** 임시잠금 */
    TEMP_LOCKED,
    /** 운송 중 */
    IN_TRANSIT,
    /** 정비 중 */
    IN_REPAIR,
    /** 미회수 */
    UNRECOVERED
}
