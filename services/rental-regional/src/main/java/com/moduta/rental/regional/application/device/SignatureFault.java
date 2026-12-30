package com.moduta.rental.regional.application.device;

/** 서명 불일치 이상 건의 이유. 근거의 {@code reason}에 적는다. */
enum SignatureFault {
    /** 등록되지 않은 자전거 */
    UNKNOWN_BIKE,
    /** 자전거 사본에 없는 키 */
    UNKNOWN_KEY,
    /** 만료된 이전 키 */
    EXPIRED_KEY,
    /** 메시지의 서명이 틀림 */
    MESSAGE_SIGNATURE,
    /** 메시지의 서명은 맞고 실린 사건의 서명이 틀림 */
    EVENT_SIGNATURE,
    /** 앱이 전달한 증거의 서명이 이 자전거의 어느 키와도 맞지 않음 */
    EVIDENCE_SIGNATURE,
    /** 봉인된 사건 기록이 어느 봉인 개인키로도 열리지 않음 */
    SEAL_NOT_OPENED,
    /** 서명은 맞지만 푼 내용이 계약과 다름 */
    UNREADABLE_EVIDENCE
}
