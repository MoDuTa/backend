package com.moduta.rental.regional.domain.rent;

/** 대여 요청 상태(ERD 3.2). */
public enum RentRequestStatus {
    /** 해제 대기 */
    PENDING_UNLOCK,
    /** 대여 확정 */
    CONFIRMED,
    /** 실패 */
    FAILED
}
