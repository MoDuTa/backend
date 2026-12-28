package com.moduta.mileage.api.central.dto;

import org.jspecify.annotations.Nullable;

/** API-MIL-05 회계연도 총예산 등록·변경 요청 본문. */
public record UpsertAnnualBudgetRequest(
        @Nullable Integer fiscalYear,
        @Nullable String totalBudget,
        @Nullable String changeReason,
        @Nullable String expectedTotalBudget) {}
