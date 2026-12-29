package com.moduta.payment.domain.history;

/** 이력을 남기는 대상. */
public enum TargetType {
    PAYMENT,
    REFUND,
    /** 대상 번호는 원 결제의 번호다. */
    ABNORMAL_CANCEL
}
