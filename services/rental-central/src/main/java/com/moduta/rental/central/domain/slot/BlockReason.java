package com.moduta.rental.central.domain.slot;

/** 새 대여가 막힌 이유(API-RNT-46·50) */
public enum BlockReason {
    /** 자리를 다른 대여 요청이나 대여가 차지함 */
    SLOT,
    /** 반영 대기 요금이 있음 */
    FEE_PENDING
}
