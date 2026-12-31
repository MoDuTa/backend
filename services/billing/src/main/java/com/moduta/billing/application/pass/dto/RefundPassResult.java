package com.moduta.billing.application.pass.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-BIL-04 이용권 환불. 환불 시도의 지금 상태. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPassResult {

    /** 이번 요청으로 환불을 새로 접수했는지 */
    private final boolean isCreated;

    private final String refundAttemptId;
    private final String passId;
    private final String status;
    private final int amount;
    private final String refundRule;

    /** 환불이 끝나야 있다 */
    private final @Nullable Integer cardCancelAmount;

    private final @Nullable Integer mileageRestoreAmount;

    /** 거절됐을 때만 있다 */
    private final @Nullable String failReason;

    private final OffsetDateTime requestedAt;
}
