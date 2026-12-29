package com.moduta.payment.domain.payment;

/** 승인 요청을 처리했지만 결제가 대기로 남은 사유(API-PAY-01). */
public enum PendingReason {
    /** 잔액이 부족해 사용액을 다시 고른다(F-PAY-01 E2). */
    MILEAGE_INSUFFICIENT,
    /** mileage의 답을 받지 못해 잠시 뒤 다시 요청한다(F-PAY-01 E3). */
    MILEAGE_UNAVAILABLE
}
