package com.moduta.simulator.domain.device;

/** 잠그기의 결과(API-SIM-05의 {@code lockOutcome}). */
public enum LockOutcome {
    LOCKED,
    /** 레버 덜 잠김 재현. 열림 그대로 두고 '완전히 잠기지 않음' 잠금 결과를 만들었다. */
    HALF_LOCKED,
    /** 이미 잠겨 있어 잠금 결과를 만들지 않았다. */
    ALREADY_LOCKED,
    /** 도착한 뒤 잠근다. */
    PENDING_ARRIVAL
}
