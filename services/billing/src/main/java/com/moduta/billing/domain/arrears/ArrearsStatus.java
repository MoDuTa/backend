package com.moduta.billing.domain.arrears;

/** 미납의 상태(ERD 3장 arrears) */
public enum ArrearsStatus {
    UNPAID,
    PAID,
    /** 정정으로 0원이 됨 */
    CANCELED
}
