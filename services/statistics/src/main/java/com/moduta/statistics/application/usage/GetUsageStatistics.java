package com.moduta.statistics.application.usage;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.application.usage.dto.GetUsageStatisticsCommand;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.PeriodResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.SummaryResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.TenantUsageResult;
import com.moduta.statistics.application.usage.dto.UsageStatisticsResult.TrendPointResult;
import com.moduta.statistics.config.StatisticsProperties;
import com.moduta.statistics.domain.StatisticsErrorCode;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.ListedTenantRow;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import com.moduta.statistics.domain.usage.UnavailableReason;
import com.moduta.statistics.domain.usage.UsageAggregateRepository;
import com.moduta.statistics.domain.usage.UsageAggregateRepository.DailyUsageRow;
import com.moduta.statistics.domain.usage.UsageChangeCalculator;
import com.moduta.statistics.domain.usage.UsageChangeCalculator.CountChange;
import com.moduta.statistics.domain.usage.UsageChangeCalculator.UniqueUserSummary;
import com.moduta.statistics.domain.usage.UsagePeriod;
import com.moduta.statistics.domain.usage.UsagePeriod.DateBucket;
import com.moduta.statistics.domain.usage.UsageUnit;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-STT-01 전국·지자체별 이용 현황 조회.
 *
 * <p>외부 서비스를 호출하지 않고 사전 집계(`usage_daily`), 일별 익명 키(`daily_user`), 지자체 사본(`tenant_snapshot`)에서
 * 요약, 직전 동기간 증감·증감률, 구간별 추이, 지자체별 목록을 산출한다(D-STT-01·06·07·15·20).
 */
@Service
@RequiredArgsConstructor
public class GetUsageStatistics {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String SCOPE_NATIONAL = "NATIONAL";
    private static final String SCOPE_TENANT = "TENANT";

    private final UsageAggregateRepository usageAggregateRepository;
    private final TenantCopyRepository tenantCopyRepository;
    private final StatisticsProperties properties;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public UsageStatisticsResult execute(GetUsageStatisticsCommand command) {
        String tenantId = validateTenantId(command.getTenantId());
        LocalDate todayKst = clock.instant().atZone(KST).toLocalDate();
        UsagePeriod period = UsagePeriod.resolve(
                command.getPeriod(), command.getStartDate(), command.getEndDate(), command.getUnit(), todayKst);

        LocalDate oldestRetainedDate = todayKst.minusMonths(properties.uniqueUserRetentionMonths());

        String summaryTenantName = null;
        String summaryTenantStatus = null;
        if (tenantId != null) {
            Optional<TenantSnapshotRow> snap = tenantCopyRepository.findSnapshot(tenantId);
            if (snap.isPresent()) {
                summaryTenantName = snap.get().tenantName();
                summaryTenantStatus = snap.get().currentStatus() == null
                        ? null
                        : snap.get().currentStatus().name();
            }
            if (snap.isEmpty() || !snap.get().listed()) {
                return buildEmptyTenantResult(
                        tenantId, summaryTenantName, summaryTenantStatus, period, oldestRetainedDate);
            }
        }

        List<DailyUsageRow> currentRows =
                usageAggregateRepository.findDailyUsage(period.startDate(), period.endDate(), tenantId);

        long currentRentalCount = 0L;
        Instant latestReflectedAt = null;
        boolean currentHasPurged = false;
        Map<LocalDate, Long> bucketRentals = new HashMap<>();
        Set<LocalDate> purgedBucketKeys = new HashSet<>();
        Map<String, Long> tenantRentals = new HashMap<>();
        Map<String, Instant> tenantReflectedAt = new HashMap<>();
        Set<String> purgedTenants = new HashSet<>();

        for (DailyUsageRow row : currentRows) {
            currentRentalCount += row.rentalCount();
            if (latestReflectedAt == null || row.reflectedAt().isAfter(latestReflectedAt)) {
                latestReflectedAt = row.reflectedAt();
            }

            LocalDate bucketKey = bucketKey(row.useDate(), period.unit());
            bucketRentals.merge(bucketKey, (long) row.rentalCount(), Long::sum);

            if (row.uniqueUsers() == null) {
                currentHasPurged = true;
                purgedBucketKeys.add(bucketKey);
                purgedTenants.add(row.tenantId());
            }

            if (tenantId == null) {
                tenantRentals.merge(row.tenantId(), (long) row.rentalCount(), Long::sum);
                tenantReflectedAt.merge(row.tenantId(), row.reflectedAt(), (a, b) -> a.isAfter(b) ? a : b);
            }
        }

        long previousRentalCount =
                usageAggregateRepository.sumRentalCount(period.previousStartDate(), period.previousEndDate(), tenantId);
        CountChange rentalChange = UsageChangeCalculator.calculateRentalChange(currentRentalCount, previousRentalCount);

        boolean currentExpired = period.startDate().isBefore(oldestRetainedDate) || currentHasPurged;
        boolean previousExpired = period.previousStartDate().isBefore(oldestRetainedDate)
                || usageAggregateRepository.hasPurgedUniqueUsers(
                        period.previousStartDate(), period.previousEndDate(), tenantId);

        Long currentUniqueUsers = currentExpired
                ? null
                : usageAggregateRepository.countDistinctUsers(period.startDate(), period.endDate(), tenantId);
        Long previousUniqueUsers = previousExpired
                ? null
                : usageAggregateRepository.countDistinctUsers(
                        period.previousStartDate(), period.previousEndDate(), tenantId);

        UniqueUserSummary uniqueUserSummary = UsageChangeCalculator.calculateUniqueUserSummary(
                currentUniqueUsers, currentExpired, previousUniqueUsers, previousExpired);

        Map<LocalDate, Long> bucketUniqueUsers = period.endDate().isBefore(oldestRetainedDate)
                ? Map.of()
                : usageAggregateRepository.countDistinctUsersByBucket(
                        period.startDate(), period.endDate(), period.unit(), tenantId);

        List<TrendPointResult> trend =
                buildTrend(period, oldestRetainedDate, bucketRentals, bucketUniqueUsers, purgedBucketKeys);

        List<TenantUsageResult> tenants;
        if (tenantId != null) {
            tenants = List.of();
        } else {
            boolean periodStartsBeforeRetention = period.startDate().isBefore(oldestRetainedDate);
            Map<String, Long> uniqueUsersByTenant = periodStartsBeforeRetention
                    ? Map.of()
                    : usageAggregateRepository.countDistinctUsersByTenant(period.startDate(), period.endDate());
            tenants = buildTenantList(
                    tenantCopyRepository.findListedTenants(),
                    periodStartsBeforeRetention,
                    tenantRentals,
                    uniqueUsersByTenant,
                    purgedTenants,
                    tenantReflectedAt);
        }

        return UsageStatisticsResult.builder()
                .scope(tenantId == null ? SCOPE_NATIONAL : SCOPE_TENANT)
                .period(PeriodResult.builder()
                        .startDate(period.startDate())
                        .endDate(period.endDate())
                        .days(period.days())
                        .previousStartDate(period.previousStartDate())
                        .previousEndDate(period.previousEndDate())
                        .unit(period.unit().name())
                        .build())
                .summary(SummaryResult.builder()
                        .tenantId(tenantId)
                        .tenantName(summaryTenantName)
                        .tenantStatus(summaryTenantStatus)
                        .rentalCount(currentRentalCount)
                        .uniqueUsers(uniqueUserSummary.uniqueUsers())
                        .uniqueUsersUnavailableReason(reasonName(uniqueUserSummary.uniqueUsersUnavailableReason()))
                        .previousRentalCount(previousRentalCount)
                        .rentalCountChange(rentalChange.change())
                        .rentalCountChangeRate(rentalChange.changeRate())
                        .rentalCountChangeRateUnavailableReason(reasonName(rentalChange.unavailableReason()))
                        .previousUniqueUsers(uniqueUserSummary.previousUniqueUsers())
                        .uniqueUsersChange(uniqueUserSummary.uniqueUsersChange())
                        .uniqueUsersChangeRate(uniqueUserSummary.uniqueUsersChangeRate())
                        .uniqueUsersChangeUnavailableReason(
                                reasonName(uniqueUserSummary.uniqueUsersChangeUnavailableReason()))
                        .reflectedAt(toKstOffset(latestReflectedAt))
                        .build())
                .trend(trend)
                .tenants(tenants)
                .build();
    }

    private static UsageStatisticsResult buildEmptyTenantResult(
            String tenantId,
            @Nullable String tenantName,
            @Nullable String tenantStatus,
            UsagePeriod period,
            LocalDate oldestRetainedDate) {
        CountChange rentalChange = UsageChangeCalculator.calculateRentalChange(0L, 0L);
        boolean currentExpired = period.startDate().isBefore(oldestRetainedDate);
        boolean previousExpired = period.previousStartDate().isBefore(oldestRetainedDate);
        UniqueUserSummary uniqueUserSummary = UsageChangeCalculator.calculateUniqueUserSummary(
                currentExpired ? null : 0L, currentExpired, previousExpired ? null : 0L, previousExpired);
        List<TrendPointResult> trend = buildTrend(period, oldestRetainedDate, Map.of(), Map.of(), Set.of());

        return UsageStatisticsResult.builder()
                .scope(SCOPE_TENANT)
                .period(PeriodResult.builder()
                        .startDate(period.startDate())
                        .endDate(period.endDate())
                        .days(period.days())
                        .previousStartDate(period.previousStartDate())
                        .previousEndDate(period.previousEndDate())
                        .unit(period.unit().name())
                        .build())
                .summary(SummaryResult.builder()
                        .tenantId(tenantId)
                        .tenantName(tenantName)
                        .tenantStatus(tenantStatus)
                        .rentalCount(0L)
                        .uniqueUsers(uniqueUserSummary.uniqueUsers())
                        .uniqueUsersUnavailableReason(reasonName(uniqueUserSummary.uniqueUsersUnavailableReason()))
                        .previousRentalCount(0L)
                        .rentalCountChange(rentalChange.change())
                        .rentalCountChangeRate(rentalChange.changeRate())
                        .rentalCountChangeRateUnavailableReason(reasonName(rentalChange.unavailableReason()))
                        .previousUniqueUsers(uniqueUserSummary.previousUniqueUsers())
                        .uniqueUsersChange(uniqueUserSummary.uniqueUsersChange())
                        .uniqueUsersChangeRate(uniqueUserSummary.uniqueUsersChangeRate())
                        .uniqueUsersChangeUnavailableReason(
                                reasonName(uniqueUserSummary.uniqueUsersChangeUnavailableReason()))
                        .reflectedAt(null)
                        .build())
                .trend(trend)
                .tenants(List.of())
                .build();
    }

    private static List<TrendPointResult> buildTrend(
            UsagePeriod period,
            LocalDate oldestRetainedDate,
            Map<LocalDate, Long> bucketRentals,
            Map<LocalDate, Long> bucketUniqueUsers,
            Set<LocalDate> purgedBucketKeys) {
        List<DateBucket> buckets = period.buckets();
        List<TrendPointResult> result = new ArrayList<>(buckets.size());
        for (DateBucket bucket : buckets) {
            LocalDate key = bucketKey(bucket.startDate(), period.unit());
            long rentalCount = bucketRentals.getOrDefault(key, 0L);
            boolean expired = bucket.startDate().isBefore(oldestRetainedDate) || purgedBucketKeys.contains(key);
            result.add(TrendPointResult.builder()
                    .bucketStartDate(bucket.startDate())
                    .bucketEndDate(bucket.endDate())
                    .rentalCount(rentalCount)
                    .uniqueUsers(expired ? null : bucketUniqueUsers.getOrDefault(key, 0L))
                    .uniqueUsersUnavailableReason(expired ? UnavailableReason.RETENTION_EXPIRED.name() : null)
                    .build());
        }
        return List.copyOf(result);
    }

    private static List<TenantUsageResult> buildTenantList(
            List<ListedTenantRow> listedTenants,
            boolean periodStartsBeforeRetention,
            Map<String, Long> tenantRentals,
            Map<String, Long> uniqueUsersByTenant,
            Set<String> purgedTenants,
            Map<String, Instant> tenantReflectedAt) {
        List<TenantUsageResult> result = new ArrayList<>(listedTenants.size());
        for (ListedTenantRow tenant : listedTenants) {
            String tid = tenant.tenantId();
            boolean expired = periodStartsBeforeRetention || purgedTenants.contains(tid);
            result.add(TenantUsageResult.builder()
                    .tenantId(tid)
                    .tenantName(tenant.tenantName())
                    .tenantStatus(
                            tenant.currentStatus() == null
                                    ? null
                                    : tenant.currentStatus().name())
                    .rentalCount(tenantRentals.getOrDefault(tid, 0L))
                    .uniqueUsers(expired ? null : uniqueUsersByTenant.getOrDefault(tid, 0L))
                    .uniqueUsersUnavailableReason(expired ? UnavailableReason.RETENTION_EXPIRED.name() : null)
                    .reflectedAt(toKstOffset(tenantReflectedAt.get(tid)))
                    .build());
        }
        return List.copyOf(result);
    }

    private static @Nullable String validateTenantId(@Nullable String tenantId) {
        if (tenantId == null) {
            return null;
        }
        if (!tenantId.matches("[0-9]{3}")) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
        return tenantId;
    }

    private static LocalDate bucketKey(LocalDate date, UsageUnit unit) {
        return switch (unit) {
            case DAY -> date;
            case WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> date.withDayOfMonth(1);
        };
    }

    private static @Nullable String reasonName(@Nullable UnavailableReason reason) {
        return reason == null ? null : reason.name();
    }

    private static @Nullable OffsetDateTime toKstOffset(@Nullable Instant instant) {
        return instant == null ? null : instant.atZone(KST).toOffsetDateTime();
    }
}
