package com.moduta.rental.regional.domain.device;

/** 앱이 틀렸다고 보고한 단말 서명을 서버가 다시 확인한 결과(ERD 3.19). */
public enum RecheckResult {
    /** 다시 확인해도 틀리거나, 맞다고 확인할 수 없음 */
    MISMATCH,
    /** 서명이 맞음. 앱이 옛 공개키로 확인했다 */
    MATCH
}
