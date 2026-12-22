package com.moduta.common.core.error;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/** 열거형이 아닌 값으로 만드는 오류 코드. 공통 오류와 저장해 둔 거절을 다시 답할 때 쓴다. */
@Getter
@RequiredArgsConstructor
public final class FixedErrorCode implements ErrorCode {

    @Getter(onMethod_ = @Override)
    @Accessors(fluent = true)
    private final String name;

    private final int status;
    private final String message;
    private final boolean isFinal;
}
