package com.moduta.billing.domain.pass;

/** 구매 주문의 상태(ERD 3.3) */
public enum PurchaseOrderStatus {
    /** 결제 대기 */
    PENDING,
    COMPLETED,
    CANCELED
}
