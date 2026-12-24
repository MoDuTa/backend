package com.moduta.rental.regional.domain.device;

/** 저장한 사건의 처리 결과(ERD 3.18). 판정과 함께 쓰는 값(APPLIED, STALE)은 그 판정을 구현할 때 더한다. */
public enum EventHandling {
    /** 기록만 함 */
    RECORDED,
    /** 대여·요청 번호가 그 자전거의 것이 아님 */
    NOT_OWNED
}
