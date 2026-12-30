package com.moduta.rental.regional.domain.device;

/** 단말 사건을 받은 경로(ERD 3.18) */
public enum ReceivedVia {
    /** 단말이 LTE로 보냄 */
    LTE,
    /** 앱이 증거로 전달 */
    APP,
    /** 앱이 봉인된 사건 기록 묶음으로 전달 */
    APP_SEALED
}
