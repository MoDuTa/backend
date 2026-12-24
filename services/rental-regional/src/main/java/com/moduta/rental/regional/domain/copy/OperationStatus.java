package com.moduta.rental.regional.domain.copy;

/** 자전거 운영 상태. bike가 원본이다. */
public enum OperationStatus {
    /** 운영 */
    ACTIVE,
    /** 점검 */
    INSPECTION,
    /** 단말 확인 필요 */
    DEVICE_CHECK
}
