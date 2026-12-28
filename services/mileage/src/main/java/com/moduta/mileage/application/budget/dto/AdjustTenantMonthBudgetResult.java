package com.moduta.mileage.application.budget.dto;

import lombok.Builder;
import lombok.Getter;

/** F-MIL-02 API-MIL-04 당월 지자체 예산 조정 결과. */
@Getter
@Builder
public class AdjustTenantMonthBudgetResult {
    private final String tenantId;
    private final String targetMonth;
    private final long allocated;
    private final String allocType;
    private final long paidTotal;
    private final String status;
    private final long unallocatedRemaining;
}
