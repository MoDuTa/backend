package com.moduta.rental.regional.domain.device;

/** 단말이 요청 하나에 대해 남긴 해제 결과(API 명세서 1.3) */
public enum UnlockResult {
    /** 열림 확인 */
    OPEN_CONFIRMED,
    /** 열림 센서 오류 */
    SENSOR_ERROR,
    /** 결과 없음. 실행하지 않았거나 실행 중 재부팅했다 */
    NONE
}
