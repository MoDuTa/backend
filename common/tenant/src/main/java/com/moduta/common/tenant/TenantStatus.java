package com.moduta.common.tenant;

/** 지자체 상태. tenant가 원본이다(공통 설계 8장). */
public enum TenantStatus {
    /** 등록 */
    REGISTERED,
    /** 준비 */
    READY,
    /** 활성 */
    ACTIVE,
    /** 운영 중지 */
    PAUSED,
    /** 운영 종료 */
    ENDED
}
