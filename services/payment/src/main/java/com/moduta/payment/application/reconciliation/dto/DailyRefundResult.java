package com.moduta.payment.application.reconciliation.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 마일리지를 복구할 환불 한 건 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyRefundResult {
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
