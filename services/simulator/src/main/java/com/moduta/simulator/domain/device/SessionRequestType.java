package com.moduta.simulator.domain.device;

/** 세션 키 요청의 종류(F-SIM-09). */
public enum SessionRequestType {
    TEMP_UNLOCK,
    SESSION_END,
    /** 상태를 바꾸지 않아 요청을 기록하지 않는다. */
    LOCK_RESULT
}
