package com.moduta.rental.regional.application.field.dto;

/** 현장 스캔의 종류 */
public enum ScanType {
    /** 수거 */
    COLLECT,
    /** 회수 */
    RECOVER,
    /** 거치 */
    DOCK,
    /** 센터 상차 */
    CENTER_LOAD,
    /** 센터 하차 */
    CENTER_UNLOAD
}
