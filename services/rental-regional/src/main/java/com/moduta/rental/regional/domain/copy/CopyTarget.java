package com.moduta.rental.regional.domain.copy;

/** 원본과 맞춰 보는 사본의 종류 */
public enum CopyTarget {
    /** 자전거 */
    BIKE,
    /** 대여소 */
    STATION,
    /** 지자체 운영 정책 */
    POLICY,
    /** 지자체 상태 */
    TENANT
}
