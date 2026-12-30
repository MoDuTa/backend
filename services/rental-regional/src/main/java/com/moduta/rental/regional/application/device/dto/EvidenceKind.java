package com.moduta.rental.regional.application.device.dto;

/** 앱이 전달하는 증거의 종류(API-RNT-04 {@code kind}) */
public enum EvidenceKind {
    /** 서명된 사건 하나 */
    EVENT,
    /** 단말 응답. 세션 종료 증거도 이것으로 온다 */
    DEVICE_RESPONSE,
    /** 단말이 서명한 미실행 거절 */
    NOT_EXECUTED_PROOF,
    /** 봉인된 사건 기록 묶음 */
    SEALED_RECORDS
}
