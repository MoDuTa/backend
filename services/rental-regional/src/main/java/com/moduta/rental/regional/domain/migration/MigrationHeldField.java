package com.moduta.rental.regional.domain.migration;

/** 사본에 없어 이관 대여를 보류하게 한 항목(F-RNT-35 E3) */
public enum MigrationHeldField {
    /** 자전거 */
    BIKE,
    /** 출발 대여소 */
    RENT_STATION,
    /** 반납 대여소 */
    RETURN_STATION
}
