package com.moduta.mileage.api.central.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-03 예산 집행 현황 조회 응답. */
@Getter
@Builder
public class BudgetOverviewResponse {

    private final AnnualResponse annual;
    private final List<MonthResponse> months;
    private final List<MigrationTotalResponse> migrationTotals;
    private final String migratedUnusedTotal;

    @Getter
    @Builder
    public static class AnnualResponse {
        private final int fiscalYear;
        private final @Nullable String totalBudget;
        private final @Nullable String remainingBudget;
        private final @Nullable String unallocatedRemaining;
        private final String expiredEarnedTotal;
        private final @Nullable OffsetDateTime registeredAt;
        private final @Nullable OffsetDateTime changedAt;
    }

    @Getter
    @Builder
    public static class MonthResponse {
        private final String targetMonth;
        private final @Nullable String planStatus;
        private final @Nullable String nationalLimit;
        private final String allocated;
        private final String paidTotal;
        private final String usedTotal;
        private final String potentialTotal;
        private final List<TenantResponse> tenants;
    }

    @Getter
    @Builder
    public static class TenantResponse {
        private final String tenantId;
        private final @Nullable String allocated;
        private final @Nullable String allocType;
        private final @Nullable String plannedAmount;
        private final String paidTotal;
        private final String usedTotal;
        private final String potentialTotal;
        private final @Nullable Double exhaustionRate;
        private final @Nullable String status;
        private final @Nullable OffsetDateTime exhaustedAt;
    }

    @Getter
    @Builder
    public static class MigrationTotalResponse {
        private final String tenantId;
        private final String migratedTotal;
        private final String expiredTotal;
    }
}
