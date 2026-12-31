package com.moduta.billing.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-PAY-02 환불 완료. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundCompletedPayload {
    private @Nullable String refundId;
    private @Nullable String refundReasonId;
    private @Nullable String paymentId;
    private @Nullable String paymentItemId;
    private @Nullable String userId;
    private @Nullable String tenantId;
    private @Nullable String itemType;
    private @Nullable Integer amount;
    private @Nullable Integer cardCancelAmount;
    private @Nullable Integer mileageRestoreAmount;
    private @Nullable OffsetDateTime completedAt;
}
