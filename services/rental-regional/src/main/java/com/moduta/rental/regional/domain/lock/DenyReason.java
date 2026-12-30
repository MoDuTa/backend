package com.moduta.rental.regional.domain.lock;

/** 반납 불가 사유(R-RNT-09, ERD 3.9). */
public enum DenyReason {
    /** 자기 지자체 비콘을 인식하지 못함 */
    NO_BEACON,
    /** 다른 지자체 비콘만 인식함 */
    OTHER_TENANT,
    /** 사본에 없는 비콘 */
    BEACON_UNKNOWN,
    /** 운영하지 않는 대여소 */
    STATION_CLOSED,
    /** 가운데 위치가 대여소에서 멂 */
    GPS_TOO_FAR
}
