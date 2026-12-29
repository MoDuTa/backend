package com.moduta.payment.domain.payment;

/** 결제가 실패로 끝난 사유(R-PAY-03). */
public enum FailReason {
    /** 결제 시뮬레이터가 승인을 거절 */
    DECLINED,
    /** 거래 조회에 거래가 없어 실패로 확정 */
    NO_TRANSACTION
}
