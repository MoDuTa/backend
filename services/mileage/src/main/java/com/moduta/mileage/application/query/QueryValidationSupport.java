package com.moduta.mileage.application.query;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_PERIOD_INVALID;

import com.moduta.common.core.error.BusinessException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** F-MIL-03·04 조회 입력 검증·KST 날짜 변환 도우미. */
final class QueryValidationSupport {

    static final ZoneOffset KST = ZoneOffset.ofHours(9);
    static final long MAX_SUMMARY_DAYS = 366L;

    private static final Pattern DATE_PATTERN = Pattern.compile("^[0-9]{4}-[0-9]{2}-[0-9]{2}$");
    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[0-9]{3}$");
    private static final Pattern RENTAL_ID_PATTERN =
            Pattern.compile("^[0-9]{3}-[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$");

    private QueryValidationSupport() {}

    static @Nullable LocalDate parseOptionalDate(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.strip();
        if (!DATE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "날짜 형식이 올바르지 않습니다(YYYY-MM-DD).");
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new BusinessException(MIL_INVALID_REQUEST, "날짜 형식이 올바르지 않습니다(YYYY-MM-DD).");
        }
    }

    static LocalDate parseRequiredDate(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "조회 시작일과 종료일은 필수입니다.");
        }
        String trimmed = raw.strip();
        if (!DATE_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "날짜 형식이 올바르지 않습니다(YYYY-MM-DD).");
        }
        try {
            return LocalDate.parse(trimmed);
        } catch (DateTimeParseException e) {
            throw new BusinessException(MIL_INVALID_REQUEST, "날짜 형식이 올바르지 않습니다(YYYY-MM-DD).");
        }
    }

    static void validateSummaryPeriod(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new BusinessException(MIL_PERIOD_INVALID);
        }
        long inclusiveDays = ChronoUnit.DAYS.between(from, to) + 1L;
        if (inclusiveDays > MAX_SUMMARY_DAYS) {
            throw new BusinessException(MIL_PERIOD_INVALID);
        }
    }

    static Instant startOfKstDay(LocalDate date) {
        return date.atStartOfDay().atOffset(KST).toInstant();
    }

    static Instant startOfNextKstDay(LocalDate date) {
        return date.plusDays(1).atStartOfDay().atOffset(KST).toInstant();
    }

    static String requireTenantId(@Nullable String tenantId) {
        if (tenantId == null || !TENANT_ID_PATTERN.matcher(tenantId).matches()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "지자체 번호는 숫자 3자리여야 합니다.");
        }
        return tenantId;
    }

    static @Nullable String normalizeOptionalTenantId(@Nullable String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return null;
        }
        return requireTenantId(tenantId.strip());
    }

    static String requireRentalId(@Nullable String rentalId) {
        if (rentalId == null || !RENTAL_ID_PATTERN.matcher(rentalId).matches()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "대여 번호 형식이 올바르지 않습니다.");
        }
        return rentalId;
    }
}
