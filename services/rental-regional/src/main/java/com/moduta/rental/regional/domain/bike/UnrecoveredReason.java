package com.moduta.rental.regional.domain.bike;

/** 미회수 자전거의 회수 사유(ERD 3.11) */
public enum UnrecoveredReason {
    /** 도난 */
    THEFT,
    /** 분실 */
    LOST,
    /** 해제 실패 */
    UNLOCK_FAIL
}
