package com.moduta.payment.domain.abnormalcancel;

/** 이상 취소의 결과. */
public enum AbnormalCancelResult {
    /** 취소를 요청하지 않았거나 결과를 모름 */
    PENDING,
    CANCELED,
    /** 거절됨. 다시 요청하지 않고 ROOT가 시스템 밖에서 처리한다(D-PAY-16). */
    REJECTED
}
