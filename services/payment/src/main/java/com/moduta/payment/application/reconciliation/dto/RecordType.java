package com.moduta.payment.application.reconciliation.dto;

/** 월 항목 목록에서 받을 목록. */
public enum RecordType {
    /** 성공한 결제의 항목 */
    PAYMENT_ITEM,
    /** 완료된 환불 */
    REFUND
}
