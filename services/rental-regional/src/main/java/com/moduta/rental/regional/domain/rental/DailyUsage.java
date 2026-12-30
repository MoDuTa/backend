package com.moduta.rental.regional.domain.rental;

/** 날짜별 대여 목록의 쓰임(API-RNT-41의 usage). 날짜의 뜻과 돌려주는 값이 다르다. */
public enum DailyUsage {
    /** 다시 집계. 그 날 시작해 지금까지 끝난 대여의 지금 값 */
    RECOUNT,
    /** 적립 대조. 그 날 종료를 기록한 대여의 처음 종료 때 값(D-RNT-102) */
    FIRST_END,
    /** 정정 재전송 대조. 그 날 정정해 다시 보낸 대여의 지금 값 */
    CORRECTED
}
