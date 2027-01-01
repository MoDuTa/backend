package com.moduta.prediction.application.query.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 기간의 평균 절대 오차와 오차 확보율 */
public record GetForecastErrorsResult(List<Summary> summaries, List<Coverage> coverages, List<Daily> daily) {

    public record Summary(
            int horizonMin,
            String forecastModelVersion,
            String calcScope,
            long errorCount,
            BigDecimal rentMae,
            BigDecimal returnMae,
            @Nullable BigDecimal stockMae) {}

    /**
     * 오차를 남긴 예측값의 비율
     *
     * @param coverageRate 구간이 끝난 예측값이 없으면 null
     */
    public record Coverage(
            int horizonMin,
            String forecastModelVersion,
            long forecastCount,
            long errorCount,
            long pendingCount,
            @Nullable BigDecimal coverageRate) {}

    public record Daily(
            LocalDate date,
            int horizonMin,
            String forecastModelVersion,
            long errorCount,
            BigDecimal rentMae,
            BigDecimal returnMae,
            @Nullable BigDecimal stockMae) {}
}
