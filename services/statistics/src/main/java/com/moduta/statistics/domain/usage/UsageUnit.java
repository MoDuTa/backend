package com.moduta.statistics.domain.usage;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.domain.StatisticsErrorCode;
import org.jspecify.annotations.Nullable;

/** API-STT-01 이용 현황 추이 단위(DAY·WEEK·MONTH). */
public enum UsageUnit {
    DAY,
    WEEK,
    MONTH;

    public static UsageUnit parse(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
        try {
            return UsageUnit.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(StatisticsErrorCode.STT_INVALID_INPUT);
        }
    }
}
