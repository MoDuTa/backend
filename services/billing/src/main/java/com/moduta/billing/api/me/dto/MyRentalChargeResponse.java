package com.moduta.billing.api.me.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-08 대여별 청구 상태 조회(본인). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class MyRentalChargeResponse {
    private final String rentalId;
    private final String chargeStatus;
    private final int amount;
    private final @Nullable String arrearsId;
    private final int refundRequestedTotal;
    private final int refundedTotal;
}
