package com.moduta.rental.regional.domain.device;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 단말 사건의 종류(API 명세서 1.3) */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum DeviceEventType {
    UNLOCK_EXEC(true),
    UNLOCK_RESULT(true),
    TEMP_UNLOCK(false),
    LOCK_RESULT(false),
    SESSION_END(false);

    /** 요청 번호를 담는지. 담지 않는 사건의 요청 번호는 null이다. */
    private final boolean hasRequestId;
}
