package com.moduta.billing.api.internal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-23 탈퇴 잠금 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LockWithdrawalResponse {
    private final String result;
    private final @Nullable String lockStatus;
    private final @Nullable Integer remainingPassCount;
    private final List<Block> blocks;

    /** 여러 건을 더한 합계라 10진 문자열이다(API 명세서 1.2). */
    private final @Nullable String unpaidTotal;

    private final @Nullable String activeWithdrawalRequestId;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Block {
        private final String reason;
        private final int count;
    }
}
