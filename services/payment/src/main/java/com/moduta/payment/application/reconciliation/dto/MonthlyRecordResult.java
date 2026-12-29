package com.moduta.payment.application.reconciliation.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 성공한 결제 항목이나 완료된 환불 한 건. 상대 종류의 값은 null */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlyRecordResult {
    private final String paymentId;
    private final String paymentItemId;
    private final String userId;
    private final String tenantId;
    private final String itemType;
    private final int amount;

    private final @Nullable String sourceType;
    private final @Nullable String sourceId;
    private final @Nullable String sourceItemId;
    private final @Nullable Integer cardAmount;
    private final @Nullable Integer mileageAmount;
    private final @Nullable OffsetDateTime closedAt;

    private final @Nullable String refundId;
    private final @Nullable String refundReasonId;
    private final @Nullable Integer cardCancelAmount;
    private final @Nullable Integer mileageRestoreAmount;
    private final @Nullable OffsetDateTime completedAt;
}
