package com.moduta.payment.domain.payment;

/** 시민이 고르는 모의 카드(Simulator R-SIM-04). 결제 시뮬레이터에 그대로 넘긴다. */
public enum MockCard {
    APPROVE,
    DECLINE,
    NO_RESPONSE_APPROVE,
    NO_RESPONSE_DECLINE,
    UNREACHABLE,
    LATE_APPROVE
}
