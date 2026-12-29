package com.moduta.payment.application.refund.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 환불 한 건의 지금 상태 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundResult {
    private final String refundId;
    private final String refundReasonId;
    private final String paymentId;
    private final String paymentItemId;
    private final String tenantId;
    private final String userId;
    private final int amount;
    private final int cardCancelAmount;
    private final int mileageRestoreAmount;
    private final String status;
    private final @Nullable String failReason;
    private final @Nullable String declineReason;
    private final OffsetDateTime acceptedAt;
    private final @Nullable OffsetDateTime completedAt;
}
