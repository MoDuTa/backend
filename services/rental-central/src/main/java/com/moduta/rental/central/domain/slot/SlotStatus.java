package com.moduta.rental.central.domain.slot;

/** 이용자 선점 자리의 상태 */
public enum SlotStatus {
    /** 비어 있음 */
    EMPTY,
    /** 대여 요청이나 대여가 차지함. 둘 중 무엇인지는 지역 rental만 안다 */
    OCCUPIED,
    /** 탈퇴 잠금 */
    WITHDRAW_LOCKED
}
