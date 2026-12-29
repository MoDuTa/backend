package com.moduta.payment.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-11 월 합계. 금액의 합계는 10진 문자열이다 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MonthlySummaryResponse {
    private final String tenantId;
    private final String month;
    private final long paymentItemCount;
    private final String itemAmountTotal;
    private final String cardAmountTotal;
    private final String mileageAmountTotal;
    private final long refundCount;
    private final String refundAmountTotal;
    private final String cardCancelAmountTotal;
    private final String mileageRestoreAmountTotal;
}
