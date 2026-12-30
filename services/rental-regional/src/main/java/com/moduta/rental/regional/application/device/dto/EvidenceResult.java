package com.moduta.rental.regional.application.device.dto;

/** 증거 하나의 접수 결과(API-RNT-04 {@code result}) */
public enum EvidenceResult {
    /** 접수. 이미 처리했거나 기록만 한 증거도 든다 */
    ACCEPTED,
    /** 서명이나 소속이 맞지 않아 버림 */
    DISCARDED,
    /** 판정을 미룸. 앱이 지우지 않고 다시 보낸다 */
    DEFERRED
}
