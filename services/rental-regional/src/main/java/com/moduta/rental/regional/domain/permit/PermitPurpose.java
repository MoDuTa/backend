package com.moduta.rental.regional.domain.permit;

/** 허가 토큰의 용도(ERD 3.3). */
public enum PermitPurpose {
    /** 대여 요청 */
    RENT,
    /** 임시잠금 해제 */
    TEMP_UNLOCK,
    /** 상태 확인. 이 토큰으로는 허가값을 주지 않는다 */
    STATUS_CHECK
}
