package com.moduta.rental.regional.domain.device;

/** 저장한 사건의 처리 결과(ERD 3.18). 이용 상태의 앞뒤를 가리는 값(STALE)은 반납 판정을 구현할 때 더한다. */
public enum EventHandling {
    /** 대여를 확정하는 데 씀. 시각을 다시 계산하지 않는다 */
    APPLIED,
    /** 기록만 함 */
    RECORDED,
    /** 대여·요청 번호가 그 자전거의 것이 아님 */
    NOT_OWNED
}
