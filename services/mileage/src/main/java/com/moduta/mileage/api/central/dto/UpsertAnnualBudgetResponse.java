package com.moduta.mileage.api.central.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-05 회계연도 총예산 등록·변경 응답. */
@Getter
@Builder
public class UpsertAnnualBudgetResponse {
    private final int fiscalYear;
    private final String totalBudget;
    private final String remainingBudget;
    private final @Nullable String unallocatedRemaining;
    private final String changeType;

    @JsonProperty("isAllocationStarted")
    private final boolean allocationStarted;
}
