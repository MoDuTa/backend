package com.moduta.payment.application.reconciliation.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 지자체 하나의 월 합계 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySummaryResult {
    private final String tenantId;
    private final String month;
    private final long paymentItemCount;
    private final long itemAmountTotal;
    private final long cardAmountTotal;
    private final long mileageAmountTotal;
    private final long refundCount;
    private final long refundAmountTotal;
    private final long cardCancelAmountTotal;
    private final long mileageRestoreAmountTotal;
}
