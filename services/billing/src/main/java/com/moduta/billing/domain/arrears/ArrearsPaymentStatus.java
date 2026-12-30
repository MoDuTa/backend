package com.moduta.billing.domain.arrears;

/** 미납 결제 요청의 상태(ERD 3.12) */
public enum ArrearsPaymentStatus {
    /** 결제 확인 중 */
    CHECKING,
    /** 결제에 성공해 미납에 반영함 */
    APPLIED,
    /** 결제가 성립하지 않고 끝남 */
    ENDED
}
