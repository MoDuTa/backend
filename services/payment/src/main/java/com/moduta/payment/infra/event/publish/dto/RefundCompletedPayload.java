package com.moduta.payment.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** EV-PAY-02 환불 완료 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RefundCompletedPayload {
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
