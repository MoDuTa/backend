package com.moduta.statistics.domain.usage;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/**
 * F-STT-01, R-STT-03, D-STT-01·11 직전 동기간 대비 대여 건수·실이용자 수 증감 및 증감률 계산.
 *
 * <p>증감률은 소수 첫째 자리까지(HALF_UP) 반올림하며, 직전 0건(0명)은 증감은 유지하고 증감률만 {@code NO_PREVIOUS}로 표기한다.
 */
public final class UsageChangeCalculator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private UsageChangeCalculator() {}

    public static CountChange calculateRentalChange(long currentCount, long previousCount) {
        long change = currentCount - previousCount;
        if (previousCount == 0L) {
            return new CountChange(change, null, UnavailableReason.NO_PREVIOUS);
        }
        return new CountChange(change, rate(change, previousCount), null);
    }

    public static UniqueUserSummary calculateUniqueUserSummary(
            @Nullable Long currentUniqueUsers,
            boolean currentExpired,
            @Nullable Long previousUniqueUsers,
            boolean previousExpired) {
        Long resolvedCurrent = currentExpired ? null : currentUniqueUsers;
        UnavailableReason currentReason = currentExpired ? UnavailableReason.RETENTION_EXPIRED : null;
        Long resolvedPrevious = previousExpired ? null : previousUniqueUsers;

        if (currentExpired || previousExpired || resolvedCurrent == null || resolvedPrevious == null) {
            return new UniqueUserSummary(
                    resolvedCurrent, currentReason, resolvedPrevious, null, null, UnavailableReason.RETENTION_EXPIRED);
        }

        long change = resolvedCurrent - resolvedPrevious;
        if (resolvedPrevious == 0L) {
            return new UniqueUserSummary(
                    resolvedCurrent, null, resolvedPrevious, change, null, UnavailableReason.NO_PREVIOUS);
        }
        return new UniqueUserSummary(
                resolvedCurrent, null, resolvedPrevious, change, rate(change, resolvedPrevious), null);
    }

    private static BigDecimal rate(long change, long previous) {
        return BigDecimal.valueOf(change)
                .multiply(HUNDRED)
                .divide(BigDecimal.valueOf(previous), 1, RoundingMode.HALF_UP);
    }

    public record CountChange(
            long change,
            @Nullable BigDecimal changeRate,
            @Nullable UnavailableReason unavailableReason) {}

    public record UniqueUserSummary(
            @Nullable Long uniqueUsers,
            @Nullable UnavailableReason uniqueUsersUnavailableReason,
            @Nullable Long previousUniqueUsers,
            @Nullable Long uniqueUsersChange,
            @Nullable BigDecimal uniqueUsersChangeRate,
            @Nullable UnavailableReason uniqueUsersChangeUnavailableReason) {}
}
