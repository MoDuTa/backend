package com.moduta.mileage.api.central.dto;

import lombok.Builder;
import lombok.Getter;

/** API-MIL-04 당월 지자체 예산 조정 응답. */
@Getter
@Builder
public class AdjustTenantMonthBudgetResponse {
    private final String tenantId;
    private final String targetMonth;
    private final String allocated;
    private final String allocType;
    private final String paidTotal;
    private final String status;
    private final String unallocatedRemaining;
}
