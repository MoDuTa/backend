package com.moduta.rental.central.domain.slot;

/** 자리 잡기와 다시 잡기를 거절한 이유(API-RNT-48·49) */
public enum SlotRejectCode {
    /** 자리에 다른 대여 요청이나 대여가 있음 */
    SLOT_OCCUPIED,
    /** 탈퇴 잠금 */
    WITHDRAW_LOCKED,
    /** 반영 대기 요금이 있음. 다시 잡기에는 쓰지 않는다 */
    FEE_PENDING,
    /** 이미 해제한 번호. 다시 잡기는 그 차수나 뒤 차수의 해제를 받은 번호 */
    ALREADY_RELEASED
}
