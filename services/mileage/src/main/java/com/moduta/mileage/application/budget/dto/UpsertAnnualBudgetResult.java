package com.moduta.mileage.application.budget.dto;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-02 API-MIL-05 총예산 등록·변경 결과. */
@Getter
@Builder
public class UpsertAnnualBudgetResult {
    private final int fiscalYear;
    private final long totalBudget;
    private final long remainingBudget;
    private final @Nullable Long unallocatedRemaining;
    private final String changeType;
    private final boolean allocationStarted;
}
