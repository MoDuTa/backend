package com.moduta.billing.application.withdrawal.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-13 회원 탈퇴 전 청구 확인. 잠갔는지와 잠그지 않은 이유. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class LockWithdrawalResult {

    public static final String LOCKED = "LOCKED";
    public static final String BLOCKED = "BLOCKED";
    public static final String NOT_LOCKED = "NOT_LOCKED";

    private final String result;

    /** 이 탈퇴 요청의 기록 상태. 기록이 없으면 null */
    private final @Nullable String lockStatus;

    /** 잠갔을 때만 있다 */
    private final @Nullable Integer remainingPassCount;

    @Builder.Default
    private final List<Block> blocks = List.of();

    /** 전국 미납 합계(원). 미납으로 막혔을 때만 있다 */
    private final @Nullable Long unpaidTotal;

    /** 지금 잠금을 가진 다른 탈퇴 요청. 잠그지 않았고 그런 요청이 있을 때만 있다 */
    private final @Nullable String activeWithdrawalRequestId;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Block {
        private final String reason;
        private final int count;
    }
}
