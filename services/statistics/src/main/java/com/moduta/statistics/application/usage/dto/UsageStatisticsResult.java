package com.moduta.statistics.application.usage.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STT-01 전국·지자체별 이용 현황 조회 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UsageStatisticsResult {

    private final String scope;
    private final PeriodResult period;
    private final SummaryResult summary;
    private final List<TrendPointResult> trend;
    private final List<TenantUsageResult> tenants;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class PeriodResult {
        private final LocalDate startDate;
        private final LocalDate endDate;
        private final int days;
        private final LocalDate previousStartDate;
        private final LocalDate previousEndDate;
        private final String unit;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class SummaryResult {
        private final @Nullable String tenantId;
        private final @Nullable String tenantName;
        private final @Nullable String tenantStatus;
        private final long rentalCount;
        private final @Nullable Long uniqueUsers;
        private final @Nullable String uniqueUsersUnavailableReason;
        private final long previousRentalCount;
        private final long rentalCountChange;
        private final @Nullable BigDecimal rentalCountChangeRate;
        private final @Nullable String rentalCountChangeRateUnavailableReason;
        private final @Nullable Long previousUniqueUsers;
        private final @Nullable Long uniqueUsersChange;
        private final @Nullable BigDecimal uniqueUsersChangeRate;
        private final @Nullable String uniqueUsersChangeUnavailableReason;
        private final @Nullable OffsetDateTime reflectedAt;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class TrendPointResult {
        private final LocalDate bucketStartDate;
        private final LocalDate bucketEndDate;
        private final long rentalCount;
        private final @Nullable Long uniqueUsers;
        private final @Nullable String uniqueUsersUnavailableReason;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class TenantUsageResult {
        private final String tenantId;
        private final @Nullable String tenantName;
        private final @Nullable String tenantStatus;
        private final long rentalCount;
        private final @Nullable Long uniqueUsers;
        private final @Nullable String uniqueUsersUnavailableReason;
        private final @Nullable OffsetDateTime reflectedAt;
    }
}
