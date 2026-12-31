package com.moduta.billing.api.me.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-05 이용권 환불 요청 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPassResponse {
    private final String refundAttemptId;
    private final String passId;
    private final String status;
    private final int amount;
    private final String refundRule;
    private final @Nullable Integer cardCancelAmount;
    private final @Nullable Integer mileageRestoreAmount;
    private final @Nullable String failReason;
    private final OffsetDateTime requestedAt;
}
