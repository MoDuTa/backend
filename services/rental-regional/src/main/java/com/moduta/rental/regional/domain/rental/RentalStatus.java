package com.moduta.rental.regional.domain.rental;

/** 대여 상태(ERD 3.4) */
public enum RentalStatus {
    /** 이용 중 */
    RIDING,
    /** 연체 */
    OVERDUE,
    /** 종료 */
    ENDED
}
