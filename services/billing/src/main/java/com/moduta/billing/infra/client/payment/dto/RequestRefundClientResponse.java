package com.moduta.billing.infra.client.payment.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-08 환불 요청 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RequestRefundClientResponse {
    private @Nullable String refundId;
    private @Nullable String refundReasonId;
    private @Nullable String paymentId;
    private @Nullable String paymentItemId;
    private @Nullable Integer amount;
    private @Nullable Integer cardCancelAmount;
    private @Nullable Integer mileageRestoreAmount;
    private @Nullable String status;
    private @Nullable String failReason;
    private @Nullable String declineReason;
    private @Nullable OffsetDateTime completedAt;
}
