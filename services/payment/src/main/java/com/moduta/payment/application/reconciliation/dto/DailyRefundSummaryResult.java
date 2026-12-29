package com.moduta.payment.application.reconciliation.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-PAY-09 월 대사·환불 대조 자료 제공. 지자체 하나의 하루 환불 합계 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyRefundSummaryResult {
    private final String tenantId;
    private final String date;
    private final long refundCount;
    private final long mileageRestoreAmountTotal;
}
