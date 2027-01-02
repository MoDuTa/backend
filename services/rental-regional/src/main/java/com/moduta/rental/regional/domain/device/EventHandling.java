package com.moduta.rental.regional.domain.device;

/** 저장한 사건의 처리 결과(ERD 3.18). */
public enum EventHandling {
    /** 상태나 판정에 반영함. 시각을 다시 계산하지 않는다 */
    APPLIED,
    /** 기록만 함 */
    RECORDED,
    /** 이용 상태를 바꾼 사건보다 앞이라 상태를 바꾸지 않음 */
    STALE,
    /** 대여·요청 번호가 그 자전거의 것이 아님 */
    NOT_OWNED
}
