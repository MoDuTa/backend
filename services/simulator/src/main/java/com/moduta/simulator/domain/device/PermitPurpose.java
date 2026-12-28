package com.moduta.simulator.domain.device;

/** 허가 토큰의 용도(Rent API 명세서 1.3). 상태 확인은 난수를 내지 않아 {@code unlock_attempt}에 저장하지 않는다. */
public enum PermitPurpose {
    RENT,
    TEMP_UNLOCK,
    STATUS_CHECK
}
