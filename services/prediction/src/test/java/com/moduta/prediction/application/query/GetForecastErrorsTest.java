package com.moduta.prediction.application.query;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Coverage;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Daily;
import com.moduta.prediction.application.query.dto.GetForecastErrorsResult.Summary;
import com.moduta.prediction.domain.QueryPeriod;
import com.moduta.prediction.domain.forecast.ForecastFilter;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-02 예측 오차. 지금은 2026-12-29 09:00이다. */
@PredictionTest
class GetForecastErrorsTest {

    private static final QueryPeriod TWO_DAYS = new QueryPeriod(
            OffsetDateTime.parse("2026-12-28T00:00:00+09:00"), OffsetDateTime.parse("2026-12-30T00:00:00+09:00"));

    @Autowired
    GetForecastErrors getForecastErrors;

    @Autowired
    Rows rows;

    /** 28일 23:50의 셋, 29일 00:00의 둘(다른 버전 하나), 아직 끝나지 않은 08:50의 하나, 기간 밖 하나 */
    @BeforeEach
    void fill() {
        forecast("2026-12-28T23:50:00+09:00", "001-S1", 30, "fc-1");
        error("2026-12-28T23:50:00+09:00", "001-S1", 30, "fc-1", "1.5", "-0.5", "-2", "false, false, 0");
        forecast("2026-12-28T23:50:00+09:00", "001-S2", 30, "fc-1");
        error("2026-12-28T23:50:00+09:00", "001-S2", 30, "fc-1", "-0.5", "1", null, "true, false, 0");
        forecast("2026-12-28T23:50:00+09:00", "001-S3", 30, "fc-1");
        forecast("2026-12-29T00:00:00+09:00", "001-S1", 30, "fc-1");
        error("2026-12-29T00:00:00+09:00", "001-S1", 30, "fc-1", "0", "1", "3", "false, false, -2");
        forecast("2026-12-29T00:00:00+09:00", "001-S1", 60, "fc-2");
        error("2026-12-29T00:00:00+09:00", "001-S1", 60, "fc-2", "2", "0", "1", "false, true, 0");
        forecast("2026-12-29T08:50:00+09:00", "001-S1", 30, "fc-1");
        forecast("2026-12-30T00:00:00+09:00", "001-S1", 30, "fc-1");
    }

    private void forecast(String baseAt, String stationId, int horizonMin, String version) {
        rows.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('" + baseAt + "', '" + baseAt
                + "') ON CONFLICT DO NOTHING");
        rows.run("INSERT INTO forecast (base_at, station_id, horizon_min, horizon_end_at, expected_rent,"
                + " expected_return, expected_stock, policy, forecast_model_version) VALUES ('" + baseAt + "', '"
                + stationId + "', " + horizonMin + ", '" + baseAt + "'::timestamptz + interval '" + horizonMin
                + " minutes', 1, 1, 1, 'TCN', '" + version + "')");
    }

    private void error(
            String baseAt,
            String stationId,
            int horizonMin,
            String version,
            String rent,
            String giveback,
            @Nullable String stock,
            String intervention) {
        rows.run("INSERT INTO forecast_error (base_at, station_id, horizon_min, forecast_model_version, evaluated_at,"
                + " actual_rent, actual_return, calc_scope, actual_stock, stock_error, rent_error, return_error,"
                + " is_mileage_on, is_truck_pending, truck_net_change) VALUES ('" + baseAt + "', '" + stationId + "', "
                + horizonMin + ", '" + version + "', now(), 1, 1, "
                + (stock == null ? "'USAGE_ONLY', NULL, NULL" : "'ALL', 1, " + stock) + ", " + rent + ", " + giveback
                + ", " + intervention + ")");
    }

    private static BigDecimal number(String value) {
        return new BigDecimal(value);
    }

    @Test
    @DisplayName("F-PRD-02 3단계 구간·버전·산출 범위별과 한국 날짜별 평균 절대 오차, 확보율을 낸다(R-PRD-07)")
    void averages() {
        GetForecastErrorsResult result = getForecastErrors.execute(new ForecastFilter(TWO_DAYS, null, null), false);

        assertThat(result.summaries())
                .containsExactly(
                        new Summary(30, "fc-1", "ALL", 2, number("0.7500"), number("0.7500"), number("2.5000")),
                        new Summary(30, "fc-1", "USAGE_ONLY", 1, number("0.5000"), number("1.0000"), null),
                        new Summary(60, "fc-2", "ALL", 1, number("2.0000"), number("0.0000"), number("1.0000")));
        assertThat(result.coverages())
                .containsExactly(
                        new Coverage(30, "fc-1", 5, 3, 1, number("0.7500")),
                        new Coverage(60, "fc-2", 1, 1, 0, number("1.0000")));
        assertThat(result.daily())
                .containsExactly(
                        new Daily(
                                LocalDate.parse("2026-12-28"),
                                30,
                                "fc-1",
                                2,
                                number("1.0000"),
                                number("0.7500"),
                                number("2.0000")),
                        new Daily(
                                LocalDate.parse("2026-12-29"),
                                30,
                                "fc-1",
                                1,
                                number("0.0000"),
                                number("1.0000"),
                                number("3.0000")),
                        new Daily(
                                LocalDate.parse("2026-12-29"),
                                60,
                                "fc-2",
                                1,
                                number("2.0000"),
                                number("0.0000"),
                                number("1.0000")));
    }

    @Test
    @DisplayName("R-PRD-07 마일리지·미완료 작업·재배치의 영향이 있던 예측값은 평균에서만 빼고 확보율은 그대로 둔다")
    void excludesIntervened() {
        GetForecastErrorsResult result = getForecastErrors.execute(new ForecastFilter(TWO_DAYS, null, null), true);

        assertThat(result.summaries())
                .containsExactly(
                        new Summary(30, "fc-1", "ALL", 1, number("1.5000"), number("0.5000"), number("2.0000")));
        assertThat(result.daily()).extracting(Daily::date).containsExactly(LocalDate.parse("2026-12-28"));
        assertThat(result.coverages()).extracting(Coverage::errorCount).containsExactly(3L, 1L);
    }

    @Test
    @DisplayName("API-PRD-06 예측 모델 버전과 대여소로 좁히고, 구간이 끝난 예측값이 없으면 확보율은 null, 기간 밖은 빈 결과다")
    void filters() {
        assertThat(getForecastErrors
                        .execute(new ForecastFilter(TWO_DAYS, "fc-2", null), false)
                        .coverages())
                .containsExactly(new Coverage(60, "fc-2", 1, 1, 0, number("1.0000")));
        assertThat(getForecastErrors
                        .execute(new ForecastFilter(TWO_DAYS, null, "001-S2"), false)
                        .summaries())
                .containsExactly(new Summary(30, "fc-1", "USAGE_ONLY", 1, number("0.5000"), number("1.0000"), null));

        QueryPeriod running = new QueryPeriod(
                OffsetDateTime.parse("2026-12-29T08:50:00+09:00"), OffsetDateTime.parse("2026-12-29T09:00:00+09:00"));
        assertThat(getForecastErrors
                        .execute(new ForecastFilter(running, null, null), false)
                        .coverages())
                .containsExactly(new Coverage(30, "fc-1", 1, 0, 1, null));

        QueryPeriod old = new QueryPeriod(
                OffsetDateTime.parse("2026-01-01T00:00:00+09:00"), OffsetDateTime.parse("2026-01-02T00:00:00+09:00"));
        assertThat(getForecastErrors.execute(new ForecastFilter(old, null, null), false))
                .isEqualTo(new GetForecastErrorsResult(List.of(), List.of(), List.of()));
    }

    @Test
    @DisplayName("F-PRD-02 입력 보존 기간 90일이 지난 예측값과 오차는 아직 지우지 않았어도 집계하지 않고, 90일이 된 것은 집계한다")
    void hidesExpired() {
        forecast("2026-09-30T08:00:00+09:00", "001-S1", 30, "fc-1");
        error("2026-09-30T08:00:00+09:00", "001-S1", 30, "fc-1", "5", "5", "5", "false, false, 0");
        forecast("2026-09-30T08:50:00+09:00", "001-S1", 30, "fc-1");
        error("2026-09-30T08:50:00+09:00", "001-S1", 30, "fc-1", "5", "5", "5", "false, false, 0");
        forecast("2026-09-30T09:00:00+09:00", "001-S1", 30, "fc-1");
        error("2026-09-30T09:00:00+09:00", "001-S1", 30, "fc-1", "1", "2", "3", "false, false, 0");
        OffsetDateTime oldest = OffsetDateTime.parse("2026-09-30T09:00:00+09:00");

        QueryPeriod expired = new QueryPeriod(oldest.minusDays(1), oldest);
        assertThat(getForecastErrors.execute(new ForecastFilter(expired, null, null), false))
                .isEqualTo(new GetForecastErrorsResult(List.of(), List.of(), List.of()));

        QueryPeriod crossing = new QueryPeriod(oldest.minusDays(1), oldest.plusDays(1));
        GetForecastErrorsResult result = getForecastErrors.execute(new ForecastFilter(crossing, null, null), false);
        assertThat(result.summaries())
                .containsExactly(
                        new Summary(30, "fc-1", "ALL", 1, number("1.0000"), number("2.0000"), number("3.0000")));
        assertThat(result.coverages()).containsExactly(new Coverage(30, "fc-1", 1, 1, 0, number("1.0000")));
        assertThat(result.daily()).extracting(Daily::errorCount).containsExactly(1L);
    }
}
