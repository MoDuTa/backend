package com.moduta.mileage.application.budget.dto;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-02 API-MIL-05 총예산 등록·변경 명령. */
@Getter
@Builder
public class UpsertAnnualBudgetCommand {
    private final @Nullable Integer fiscalYear;
    private final @Nullable String totalBudget;
    private final @Nullable String changeReason;
    private final @Nullable String expectedTotalBudget;
}
