package com.moduta.mileage.api.central.dto;

import org.jspecify.annotations.Nullable;

/** API-MIL-04 당월 지자체 예산 조정 요청 본문. */
public record AdjustTenantMonthBudgetRequest(
        @Nullable String tenantId,
        @Nullable String targetMonth,
        @Nullable String allocated,
        @Nullable String changeReason,
        @Nullable String expectedAllocated) {}
