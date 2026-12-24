package com.moduta.billing.domain.pass;

/** 이용권으로 대여할 수 없는 사유(API-BIL-20 rejectReason) */
public enum RentalRejectReason {
    /** 전국 미납 */
    ARREARS,
    WITHDRAWAL_IN_PROGRESS,
    /** 쓸 이용권이 없거나 환불·소멸됨 */
    PASS_NOT_FOUND,
    PASS_EXPIRED,
    PASS_REFUNDING
}
