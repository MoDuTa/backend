package com.moduta.billing.application.payment.dto;

/** 결제 시도가 청구에 반영된 상태(API-BIL-10 applyStatus) */
public enum PaymentApplyStatus {
    /** 결과를 확인하는 중 */
    CHECKING,
    /** 이용권을 발급했거나 미납을 납부로 반영함 */
    APPLIED,
    /** 결제가 성립하지 않고 끝남 */
    ENDED
}
