package com.moduta.mileage.application.budget;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_BUDGET_AMOUNT_INVALID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.error.ErrorCode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** F-MIL-02·10 공통 입력 파싱·KST 연월 변환 도우미. */
final class BudgetParsingSupport {

    static final ZoneOffset KST = ZoneOffset.ofHours(9);
    static final DateTimeFormatter MONTH_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[0-9]{3}$");
    private static final Pattern NON_NEGATIVE_INT_PATTERN = Pattern.compile("^[0-9]+$");
    private static final int MAX_REASON_LENGTH = 300;

    private BudgetParsingSupport() {}

    static LocalDate currentKstMonth(Instant now) {
        LocalDate kstDate = now.atOffset(KST).toLocalDate();
        return kstDate.withDayOfMonth(1);
    }

    static String formatMonth(LocalDate firstDayOfMonth) {
        return MONTH_FORMAT.format(firstDayOfMonth);
    }

    static LocalDate parseYearMonth(@Nullable String value, ErrorCode errorCode) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(errorCode);
        }
        try {
            return YearMonth.parse(value.strip(), MONTH_FORMAT).atDay(1);
        } catch (DateTimeParseException e) {
            throw new BusinessException(errorCode);
        }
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

    static long parseRequiredNonNegativeLong(@Nullable String value) {
        if (value == null || value.isBlank()) {
            throw new BusinessException(MIL_BUDGET_AMOUNT_INVALID);
        }
        String trimmed = value.strip();
        if (!NON_NEGATIVE_INT_PATTERN.matcher(trimmed).matches()) {
            throw new BusinessException(MIL_BUDGET_AMOUNT_INVALID);
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException e) {
            throw new BusinessException(MIL_BUDGET_AMOUNT_INVALID);
        }
    }

    static @Nullable Long parseOptionalNonNegativeLong(@Nullable String value) {
        if (value == null) {
            return null;
        }
        return parseRequiredNonNegativeLong(value);
    }

    static @Nullable String normalizeChangeReason(@Nullable String changeReason) {
        if (changeReason == null) {
            return null;
        }
        String trimmed = changeReason.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_REASON_LENGTH) {
            throw new BusinessException(MIL_INVALID_REQUEST, "변경 사유는 300자 이하여야 합니다.");
        }
        return trimmed;
    }
}
