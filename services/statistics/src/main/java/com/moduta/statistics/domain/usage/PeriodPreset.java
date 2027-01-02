package com.moduta.statistics.domain.usage;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.domain.StatisticsErrorCode;
import java.time.LocalDate;

/** API-STT-01 기간 프리셋(1M·3M·6M·1Y). */
public enum PeriodPreset {
    ONE_MONTH("1M", 1),
    THREE_MONTHS("3M", 3),
    SIX_MONTHS("6M", 6),
    ONE_YEAR("1Y", 12);

    private final String code;
    private final int months;

    PeriodPreset(String code, int months) {
        this.code = code;
        this.months = months;
    }

    public String code() {
        return code;
    }

    public LocalDate startDate(LocalDate today) {
        return today.minusMonths(months).plusDays(1);
    }

    public static PeriodPreset parse(String raw) {
        for (PeriodPreset preset : values()) {
            if (preset.code.equals(raw)) {
                return preset;
            }
        }
        throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
    }
}
