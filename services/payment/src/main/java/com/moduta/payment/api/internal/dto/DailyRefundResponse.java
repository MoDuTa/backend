package com.moduta.payment.api.internal.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-14 하루 환불 목록의 한 줄 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyRefundResponse {
    private final String refundId;
    private final String refundReasonId;
    private final String paymentId;
    private final String paymentItemId;
    private final String userId;
    private final String tenantId;
    private final String itemType;
    private final int amount;
    private final int cardCancelAmount;
    private final int mileageRestoreAmount;
    private final OffsetDateTime completedAt;
}
