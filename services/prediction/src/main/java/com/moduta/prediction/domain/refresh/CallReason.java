package com.moduta.prediction.domain.refresh;

/** 호출이 실패했거나 부르지 않고 끝난 사유(ERD 3.23) */
public enum CallReason {
    API_TIMEOUT,
    API_ERROR,
    BAD_RESPONSE,
    NO_RESULT,
    ABANDONED,
    NO_CENTER,
    NO_BUNDLE,
    STOCK_LAGGED,
    /** 성공이다. 부를 대여소가 없어 부르지 않았다(F-PRD-05 E4) */
    NO_TARGET_STATION
}
