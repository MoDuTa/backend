package com.moduta.prediction.domain.saturation;

/** 예측 불가 사유(R-PRD-03). 여럿이면 먼저 적은 것을 쓴다. */
public enum UnavailableReason {
    /** 이 지자체에 지금 쓸 수 있는 재고 기준이 하나도 없다 */
    NO_VALID_STANDARD,
    /** 다른 대여소의 재고 기준은 있는데 이 대여소의 것이 없다 */
    NOT_IN_STANDARD,
    NO_STOCK
}
