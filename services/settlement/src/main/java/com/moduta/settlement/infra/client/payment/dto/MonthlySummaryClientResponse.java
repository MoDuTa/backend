package com.moduta.settlement.infra.client.payment.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-PAY-11 응답. 금액의 합계는 10진 문자열이다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MonthlySummaryClientResponse {
    private @Nullable String tenantId;
    private @Nullable String month;
    private @Nullable Long paymentItemCount;
    private @Nullable String itemAmountTotal;
    private @Nullable String cardAmountTotal;
    private @Nullable String mileageAmountTotal;
    private @Nullable Long refundCount;
    private @Nullable String refundAmountTotal;
    private @Nullable String cardCancelAmountTotal;
    private @Nullable String mileageRestoreAmountTotal;
}
