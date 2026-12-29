package com.moduta.statistics.domain.usage;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** F-STT-01·03 이용 집계(`usage_daily`), 일별 익명 키(`daily_user`), 반영 완료 대여(`reflected_rental`) 저장소. */
public interface UsageAggregateRepository {

    DailyLockRow lockOrCreateDaily(String tenantId, LocalDate useDate, Instant defaultReflectedAt);

    int insertReflectedRentalIfAbsent(
            String rentalId, String tenantId, LocalDate startDate, boolean counted, String reflectSource);

    int insertDailyUserIfAbsent(String tenantId, LocalDate useDate, byte[] anonKey);

    void incrementUsageDaily(
            String tenantId, LocalDate useDate, int rentalDelta, int uniqueUserDelta, Instant reflectedAt);

    List<DailyUsageRow> findDailyUsage(LocalDate startDate, LocalDate endDate, @Nullable String tenantId);

    long sumRentalCount(LocalDate startDate, LocalDate endDate, @Nullable String tenantId);

    boolean hasPurgedUniqueUsers(LocalDate startDate, LocalDate endDate, @Nullable String tenantId);

    long countDistinctUsers(LocalDate startDate, LocalDate endDate, @Nullable String tenantId);

    Map<String, Long> countDistinctUsersByTenant(LocalDate startDate, LocalDate endDate);

    Map<LocalDate, Long> countDistinctUsersByBucket(
            LocalDate startDate, LocalDate endDate, UsageUnit unit, @Nullable String tenantId);

    record DailyLockRow(int rentalCount, @Nullable Integer uniqueUsers) {}

    record DailyUsageRow(
            String tenantId,
            LocalDate useDate,
            int rentalCount,
            @Nullable Integer uniqueUsers,
            Instant reflectedAt) {}
}
