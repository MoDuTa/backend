package com.moduta.statistics.api.central.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-STT-01 전국·지자체별 이용 현황 조회 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UsageStatisticsResponse {

    private final String scope;
    private final PeriodResponse period;
    private final SummaryResponse summary;
    private final List<TrendPointResponse> trend;
    private final List<TenantUsageResponse> tenants;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class PeriodResponse {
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
    public static class SummaryResponse {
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
    public static class TrendPointResponse {
        private final LocalDate bucketStartDate;
        private final LocalDate bucketEndDate;
        private final long rentalCount;
        private final @Nullable Long uniqueUsers;
        private final @Nullable String uniqueUsersUnavailableReason;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class TenantUsageResponse {
        private final String tenantId;
        private final @Nullable String tenantName;
        private final @Nullable String tenantStatus;
        private final long rentalCount;
        private final @Nullable Long uniqueUsers;
        private final @Nullable String uniqueUsersUnavailableReason;
        private final @Nullable OffsetDateTime reflectedAt;
    }
}
