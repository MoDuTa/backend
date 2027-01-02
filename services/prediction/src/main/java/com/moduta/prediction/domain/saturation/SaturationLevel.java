package com.moduta.prediction.domain.saturation;

/** 포화도 단계(R-PRD-02). 저장하지 않고 조회할 때 정한다. */
public enum SaturationLevel {
    SATURATED,
    NORMAL,
    SHORTAGE,
    /** 재고 기준이나 재고를 몰라 정할 수 없다. 어느 단계로도 표시하지 않는다(R-PRD-03) */
    UNAVAILABLE
}
