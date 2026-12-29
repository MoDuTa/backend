package com.moduta.statistics.domain.usage;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.domain.StatisticsErrorCode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * F-STT-01, API-STT-01 조회 기간 검증·직전 동기간·추이 구간(DAY·WEEK·MONTH) 계산.
 *
 * <p>주(WEEK)는 월요일~일요일(ISO 주), 첫 구간과 끝 구간은 조회 기간 안에서 자른다.
 */
public record UsagePeriod(
        LocalDate startDate,
        LocalDate endDate,
        int days,
        LocalDate previousStartDate,
        LocalDate previousEndDate,
        UsageUnit unit) {

    private static final DateTimeFormatter STRICT_DATE =
            DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT);

    public static UsagePeriod resolve(
            @Nullable String period,
            @Nullable String startDateRaw,
            @Nullable String endDateRaw,
            @Nullable String unitRaw,
            LocalDate todayKst) {
        UsageUnit unit = UsageUnit.parse(unitRaw);

        boolean hasPeriod = period != null;
        boolean hasCustomStart = startDateRaw != null;
        boolean hasCustomEnd = endDateRaw != null;

        if (hasPeriod && (hasCustomStart || hasCustomEnd)) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
        if (!hasPeriod && (!hasCustomStart || !hasCustomEnd)) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }

        LocalDate start;
        LocalDate end;
        if (period != null) {
            PeriodPreset preset = PeriodPreset.parse(period);
            end = todayKst;
            start = preset.startDate(todayKst);
        } else {
            start = parseStrictDate(startDateRaw);
            end = parseStrictDate(endDateRaw);
            validateCustomRange(start, end, todayKst);
        }

        int days = (int) ChronoUnit.DAYS.between(start, end) + 1;
        LocalDate prevEnd = start.minusDays(1);
        LocalDate prevStart = start.minusDays(days);
        return new UsagePeriod(start, end, days, prevStart, prevEnd, unit);
    }

    public List<DateBucket> buckets() {
        List<DateBucket> result = new ArrayList<>();
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            LocalDate bucketEnd = switch (unit) {
                case DAY -> cursor;
                case WEEK -> min(cursor.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)), endDate);
                case MONTH -> min(cursor.withDayOfMonth(cursor.lengthOfMonth()), endDate);
            };
            result.add(new DateBucket(cursor, bucketEnd));
            cursor = bucketEnd.plusDays(1);
        }
        return List.copyOf(result);
    }

    public record DateBucket(LocalDate startDate, LocalDate endDate) {}

    private static LocalDate parseStrictDate(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
        try {
            return LocalDate.parse(raw, STRICT_DATE);
        } catch (DateTimeParseException e) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
    }

    private static void validateCustomRange(LocalDate start, LocalDate end, LocalDate todayKst) {
        if (start.isAfter(end) || end.isAfter(todayKst)) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_PERIOD);
        }
        LocalDate earliestAllowed = end.minusMonths(12).plusDays(1);
        if (start.isBefore(earliestAllowed)) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_PERIOD);
        }
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }
}
