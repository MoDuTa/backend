package com.moduta.rental.central.domain.withdrawal;

/** 탈퇴 잠금을 거절한 이유(API-RNT-51) */
public enum LockRejectCode {
    /** 진행 중인 대여 요청이나 대여가 있음(D-RNT-204) */
    RENTAL_IN_PROGRESS,
    /** 반영 대기 요금이 있음 */
    FEE_PENDING,
    /** 이미 끝난 탈퇴 요청의 늦은 잠금(D-RNT-205) */
    ALREADY_RELEASED
}
