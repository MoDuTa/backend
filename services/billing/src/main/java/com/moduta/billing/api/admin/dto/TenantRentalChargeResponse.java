package com.moduta.billing.api.admin.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-BIL-09 대여별 청구 상태 조회(지자체 관리자). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class TenantRentalChargeResponse {
    private final String rentalId;
    private final String userId;
    private final String chargeStatus;
    private final int amount;
    private final @Nullable String arrearsId;
    private final int refundRequestedTotal;
    private final int refundedTotal;
}
