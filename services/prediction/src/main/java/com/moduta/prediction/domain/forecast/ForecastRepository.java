package com.moduta.prediction.domain.forecast;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 받은 대여소별 예측값(ERD 3.19). 한 대여소의 세 구간은 함께 넣는다. */
@Repository
@RequiredArgsConstructor
public class ForecastRepository {

    private final JdbcClient jdbc;

    public void save(OffsetDateTime baseAt, List<Forecast> forecasts) {
        jdbc.sql("""
                INSERT INTO forecast
                    (base_at, station_id, horizon_min, horizon_end_at, expected_rent, expected_return, expected_stock,
                     policy, forecast_model_version)
                SELECT :baseAt, station_id, horizon_min, :baseAt + horizon_min * interval '1 minute',
                       expected_rent, expected_return, expected_stock, policy, model_version
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:horizonMins AS integer[]),
                            CAST(:expectedRents AS numeric[]), CAST(:expectedReturns AS numeric[]),
                            CAST(:expectedStocks AS numeric[]), CAST(:policies AS varchar[]),
                            CAST(:modelVersions AS varchar[]))
                    AS f(station_id, horizon_min, expected_rent, expected_return, expected_stock, policy, model_version)
                """)
                .param("baseAt", baseAt)
                .param("stationIds", forecasts.stream().map(Forecast::stationId).toArray(String[]::new))
                .param(
                        "horizonMins",
                        forecasts.stream().map(Forecast::horizonMin).toArray(Integer[]::new))
                .param(
                        "expectedRents",
                        forecasts.stream().map(Forecast::expectedRent).toArray(BigDecimal[]::new))
                .param(
                        "expectedReturns",
                        forecasts.stream().map(Forecast::expectedReturn).toArray(BigDecimal[]::new))
                .param(
                        "expectedStocks",
                        forecasts.stream().map(Forecast::expectedStock).toArray(BigDecimal[]::new))
                .param("policies", forecasts.stream().map(Forecast::policy).toArray(String[]::new))
                .param(
                        "modelVersions",
                        forecasts.stream().map(Forecast::modelVersion).toArray(String[]::new))
                .update();
    }
}
