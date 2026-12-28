package com.moduta.simulator.domain.device;

/** 단말 사건의 종류(ERD 3.6). */
public enum DeviceEventType {
    UNLOCK_EXEC,
    UNLOCK_RESULT,
    TEMP_UNLOCK,
    LOCK_RESULT,
    SESSION_END
}
