package com.moduta.prediction.domain.refresh;

import org.jspecify.annotations.Nullable;

/** AI가 준 사유 코드. 판정에 쓰지 않으므로 길이가 넘쳐도 결과를 버리지 않고 앞 40자만 남긴다(API 명세서 3.3). */
public final class ReasonCodes {

    private static final int MAX_LENGTH = 40;

    private ReasonCodes() {}

    public static @Nullable String cut(@Nullable String reason) {
        if (reason == null || reason.isBlank()) {
            return null;
        }
        return reason.length() > MAX_LENGTH ? reason.substring(0, MAX_LENGTH) : reason;
    }
}
