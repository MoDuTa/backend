package com.moduta.payment.api.internal.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-PAY-13 하루 환불 합계. 복구액의 합계는 10진 문자열이다 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class DailyRefundSummaryResponse {
    private final String tenantId;
    private final String date;
    private final long refundCount;
    private final String mileageRestoreAmountTotal;
}
