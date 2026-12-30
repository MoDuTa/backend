package com.moduta.rental.regional.domain.anomaly;

/** 예외 목록의 처리 상태 */
public enum ExceptionStatus {
    /** 처리 전. 이관된 대여 요청이면 해제 대기다 */
    OPEN,
    /** 처리됨. 이관된 대여 요청이면 확정이나 실패로 결과가 정해졌다(D-RNT-224) */
    CLOSED
}
