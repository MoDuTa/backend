package com.moduta.simulator.domain.pg;

/** payment가 승인 요청에 담는 모의 카드(R-SIM-04). 승인 결과와 답할지를 정한다. */
public enum MockCard {
    APPROVE,
    DECLINE,
    NO_RESPONSE_APPROVE,
    NO_RESPONSE_DECLINE,
    UNREACHABLE,
    LATE_APPROVE;

    /** 도달 실패 카드의 요청은 받지 못한 것으로 보아 기록하지 않는다. */
    public boolean isRecorded() {
        return this != UNREACHABLE;
    }

    boolean isResponded() {
        return this == APPROVE || this == DECLINE;
    }

    MockPaymentResult result() {
        return switch (this) {
            case APPROVE, NO_RESPONSE_APPROVE, LATE_APPROVE -> MockPaymentResult.APPROVED;
            case DECLINE, NO_RESPONSE_DECLINE -> MockPaymentResult.DECLINED;
            case UNREACHABLE -> throw new IllegalStateException("도달 실패 카드는 결과가 없습니다");
        };
    }
}
