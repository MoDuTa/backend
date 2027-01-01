package com.moduta.prediction.domain.refresh;

/** 트럭 요청의 종류(D-PRD-15) */
public enum RequestType {
    /** 전체 계획. 재고 기준과 초기 목표를 새로 받는다 */
    FULL_PLAN,
    /** 전체 목표. 지금 계획의 트럭 목표만 받는다 */
    TRUCK_TARGETS
}
