package com.moduta.prediction.application.query;

import com.moduta.prediction.application.query.dto.GetForecastErrorsResult;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Coverage;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Daily;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Summary;
import com.moduta.prediction.domain.forecast.ErrorSum;
import com.moduta.prediction.domain.forecast.ForecastErrorRepository;
import com.moduta.prediction.domain.forecast.ForecastErrorTotal;
import com.moduta.prediction.domain.forecast.ForecastFilter;
import com.moduta.prediction.domain.forecast.ForecastRepository;
import com.moduta.prediction.domain.forecast.ForecastTotal;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-PRD-02 갱신 기록·예측 오차 조회: 예측 오차. 평균은 저장하지 않고 조회할 때 계산한다(R-PRD-07). */
@Service
@RequiredArgsConstructor
public class GetForecastErrors {

    /** Gateway가 기다리는 10초 안에 답하려고 둔다(안). 지자체 전체의 하루 치가 100만 줄을 넘는다 */
    private static final int TIMEOUT_SECONDS = 8;

    private final SnapshotReader snapshot;
    private final ForecastRepository forecasts;
    private final ForecastErrorRepository errors;

    /**
     * 조건에 맞는 예측값의 오차를 집계한다.
     *
     * @param excludeIntervened 마일리지나 재배치의 영향이 있던 예측값을 평균에서 뺀다. 확보율에서는 빼지 않는다
     */
    public GetForecastErrorsResult execute(ForecastFilter filter, boolean excludeIntervened) {
        return snapshot.read(
                TIMEOUT_SECONDS,
                now -> filter.retainedAt(now)
                        .map(retained -> summarize(retained, excludeIntervened, now))
                        .orElseGet(() -> new GetForecastErrorsResult(List.of(), List.of(), List.of())));
    }

    private GetForecastErrorsResult summarize(ForecastFilter filter, boolean excludeIntervened, OffsetDateTime now) {
        List<ForecastErrorTotal> errorTotals = errors.sum(filter, excludeIntervened);
        return new GetForecastErrorsResult(
                summaries(errorTotals), coverages(forecasts.count(filter, now), errorTotals), daily(errorTotals));
    }

    private record SummaryKey(int horizonMin, String modelVersion, String calcScope) {
        static final Comparator<SummaryKey> ORDER = Comparator.comparingInt(SummaryKey::horizonMin)
                .thenComparing(SummaryKey::modelVersion)
                .thenComparing(SummaryKey::calcScope);
    }

    private record DailyKey(LocalDate date, int horizonMin, String modelVersion) {
        static final Comparator<DailyKey> ORDER = Comparator.comparing(DailyKey::date)
                .thenComparingInt(DailyKey::horizonMin)
                .thenComparing(DailyKey::modelVersion);
    }

    private record CoverageKey(int horizonMin, String modelVersion) {}

    private static List<Summary> summaries(List<ForecastErrorTotal> totals) {
        return sumBy(
                        totals,
                        total -> new SummaryKey(total.horizonMin(), total.modelVersion(), total.calcScope()),
                        SummaryKey.ORDER)
                .entrySet()
                .stream()
                .map(entry -> new Summary(
                        entry.getKey().horizonMin(),
                        entry.getKey().modelVersion(),
                        entry.getKey().calcScope(),
                        entry.getValue().count(),
                        entry.getValue().rentMae(),
                        entry.getValue().returnMae(),
                        entry.getValue().stockMae()))
                .toList();
    }

    private static List<Daily> daily(List<ForecastErrorTotal> totals) {
        return sumBy(
                        totals,
                        total -> new DailyKey(total.date(), total.horizonMin(), total.modelVersion()),
                        DailyKey.ORDER)
                .entrySet()
                .stream()
                .map(entry -> new Daily(
                        entry.getKey().date(),
                        entry.getKey().horizonMin(),
                        entry.getKey().modelVersion(),
                        entry.getValue().count(),
                        entry.getValue().rentMae(),
                        entry.getValue().returnMae(),
                        entry.getValue().stockMae()))
                .toList();
    }

    private static List<Coverage> coverages(List<ForecastTotal> forecastTotals, List<ForecastErrorTotal> errorTotals) {
        Map<CoverageKey, Long> storedCounts = errorTotals.stream()
                .collect(Collectors.groupingBy(
                        total -> new CoverageKey(total.horizonMin(), total.modelVersion()),
                        Collectors.summingLong(ForecastErrorTotal::storedCount)));
        return forecastTotals.stream()
                .sorted(Comparator.comparingInt(ForecastTotal::horizonMin).thenComparing(ForecastTotal::modelVersion))
                .map(total -> {
                    long errorCount =
                            storedCounts.getOrDefault(new CoverageKey(total.horizonMin(), total.modelVersion()), 0L);
                    long endedCount = total.forecastCount() - total.pendingCount();
                    return new Coverage(
                            total.horizonMin(),
                            total.modelVersion(),
                            total.forecastCount(),
                            errorCount,
                            total.pendingCount(),
                            endedCount == 0 ? null : ErrorSum.divide(BigDecimal.valueOf(errorCount), endedCount));
                })
                .toList();
    }

    /** 평균에 쓸 오차가 없는 묶음은 뺀다. */
    private static <K> Map<K, ErrorSum> sumBy(
            List<ForecastErrorTotal> totals, Function<ForecastErrorTotal, K> key, Comparator<K> order) {
        return totals.stream()
                .filter(total -> total.sum().count() > 0)
                .collect(Collectors.toMap(key, ForecastErrorTotal::sum, ErrorSum::plus, () -> new TreeMap<>(order)));
    }
}
