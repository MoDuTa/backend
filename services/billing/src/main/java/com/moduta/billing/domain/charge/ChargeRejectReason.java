package com.moduta.billing.domain.charge;

/** 요금 정정을 최종 거절한 사유(ERD 3.10). EV-BIL-01에 담는다. */
public enum ChargeRejectReason {
    /** 대여와 다른 지자체가 보냄 */
    TENANT_MISMATCH,
    /** 앞 차수의 종료 사유가 정정할 수 있는 것이 아님 */
    NOT_THEFT_CHARGE,
    AMOUNT_INCREASED,
    /** 차액 환불의 합계가 처음 낸 금액을 넘음 */
    REFUND_OVER_PAID
}
