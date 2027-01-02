package com.moduta.prediction.api.ops.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-PRD-06 예측 오차 집계 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetForecastErrorsResponse {
    private final List<Summary> summaries;
    private final List<Coverage> coverages;
    private final List<Daily> daily;

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Summary {
        private final int horizonMin;
        private final String forecastModelVersion;
        private final String calcScope;
        private final long errorCount;
        private final BigDecimal rentMae;
        private final BigDecimal returnMae;
        private final @Nullable BigDecimal stockMae;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Coverage {
        private final int horizonMin;
        private final String forecastModelVersion;
        private final long forecastCount;
        private final long errorCount;
        private final long pendingCount;
        private final @Nullable BigDecimal coverageRate;
    }

    @Getter
    @Builder
    @AllArgsConstructor(access = AccessLevel.PRIVATE)
    public static class Daily {
        private final LocalDate date;
        private final int horizonMin;
        private final String forecastModelVersion;
        private final long errorCount;
        private final BigDecimal rentMae;
        private final BigDecimal returnMae;
        private final @Nullable BigDecimal stockMae;
    }
}
