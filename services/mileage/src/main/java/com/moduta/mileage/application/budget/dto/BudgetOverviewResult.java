package com.moduta.mileage.application.budget.dto;

import java.time.Instant;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-02 API-MIL-03 예산 집행 현황 조회 결과. */
@Getter
@Builder
public class BudgetOverviewResult {

    private final AnnualSection annual;
    private final List<MonthSection> months;
    private final List<MigrationTotalSection> migrationTotals;
    private final long migratedUnusedTotal;

    @Getter
    @Builder
    public static class AnnualSection {
        private final int fiscalYear;
        private final @Nullable Long totalBudget;
        private final @Nullable Long remainingBudget;
        private final @Nullable Long unallocatedRemaining;
        private final long expiredEarnedTotal;
        private final @Nullable Instant registeredAt;
        private final @Nullable Instant changedAt;
    }

    @Getter
    @Builder
    public static class MonthSection {
        private final String targetMonth;
        private final @Nullable String planStatus;
        private final @Nullable Long nationalLimit;
        private final long allocated;
        private final long paidTotal;
        private final long usedTotal;
        private final long potentialTotal;
        private final List<TenantSection> tenants;
    }

    @Getter
    @Builder
    public static class TenantSection {
        private final String tenantId;
        private final @Nullable Long allocated;
        private final @Nullable String allocType;
        private final @Nullable Long plannedAmount;
        private final long paidTotal;
        private final long usedTotal;
        private final long potentialTotal;
        private final @Nullable Double exhaustionRate;
        private final @Nullable String status;
        private final @Nullable Instant exhaustedAt;
    }

    @Getter
    @Builder
    public static class MigrationTotalSection {
        private final String tenantId;
        private final long migratedTotal;
        private final long expiredTotal;
    }
}
