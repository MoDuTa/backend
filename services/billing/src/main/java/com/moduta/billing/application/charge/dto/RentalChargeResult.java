package com.moduta.billing.application.charge.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 대여 하나의 청구 상태. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RentalChargeResult {
    private final String rentalId;
    private final String userId;
    private final ChargeStatus chargeStatus;

    /** 확정 요금(원). 미납이 있으면 정정까지 반영한 금액 */
    private final int amount;

    /** 0원으로 확정됐으면 null */
    private final @Nullable String arrearsId;

    private final int refundRequestedTotal;
    private final int refundedTotal;
}
