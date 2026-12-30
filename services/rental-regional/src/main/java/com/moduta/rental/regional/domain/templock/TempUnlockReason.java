package com.moduta.rental.regional.domain.templock;

/** 예비 경로를 쓰는 사유(API-RNT-07) */
public enum TempUnlockReason {
    /** 단말이 세션 없음으로 답함 */
    NO_SESSION,
    /** 앱에 세션 키가 없음 */
    KEY_LOST
}
