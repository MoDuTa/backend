package com.moduta.rental.regional.domain.rent;

/** 중앙 rental이 자리를 주지 않은 사유(API-RNT-48·49). */
public enum SlotRejection {
    /** 다른 대여 요청이나 대여가 자리에 있음 */
    SLOT_OCCUPIED,
    /** 탈퇴 처리 중 */
    WITHDRAW_LOCKED,
    /** 반영 대기 요금이 있음 */
    FEE_PENDING,
    /** 이 번호의 해제가 먼저 처리됨 */
    ALREADY_RELEASED
}
