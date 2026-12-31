package com.moduta.rental.regional.application.rent.dto;

/** 유실됐을 수 있는 이벤트를 다시 보냈는지(API-RNT-46) */
public enum ResendStatus {
    /** 다시 보냄 */
    RESENT,
    /** 아직 진행 중이거나 끝난 직후이거나 보낼 요금이 없어 보내지 않음 */
    NOT_ELIGIBLE,
    /** 같은 대여로 방금 보내 이번에는 보내지 않음 */
    THROTTLED
}
