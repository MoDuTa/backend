package com.moduta.payment.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PAY-08 결제 환불 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundPaymentResponse {
    private final String refundId;
    private final String refundReasonId;
    private final String paymentId;
    private final String paymentItemId;
    private final int amount;
    private final int cardCancelAmount;
    private final int mileageRestoreAmount;
    private final String status;
    private final @Nullable String failReason;
    private final @Nullable String declineReason;
    private final OffsetDateTime acceptedAt;
    private final @Nullable OffsetDateTime completedAt;
}
