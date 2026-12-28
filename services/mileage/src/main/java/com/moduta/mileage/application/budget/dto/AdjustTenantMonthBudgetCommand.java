package com.moduta.mileage.application.budget.dto;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-02 API-MIL-04 당월 지자체 예산 조정 명령. */
@Getter
@Builder
public class AdjustTenantMonthBudgetCommand {
    private final @Nullable String tenantId;
    private final @Nullable String targetMonth;
    private final @Nullable String allocated;
    private final @Nullable String changeReason;
    private final @Nullable String expectedAllocated;
}
