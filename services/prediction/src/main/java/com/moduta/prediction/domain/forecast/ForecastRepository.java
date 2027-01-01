package com.moduta.prediction.domain.forecast;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    /** 대여소마다 가장 최근 회차의 예측값을 구간이 짧은 것부터. 예측값이 한 번도 없었던 대여소는 들어 있지 않다. */
    public Map<String, StationForecast> findLatest(Collection<String> stationIds) {
        Map<String, StationForecast> latest = new HashMap<>();
        jdbc.sql("""
                SELECT f.base_at, f.station_id, f.horizon_min, f.expected_rent, f.expected_return, f.expected_stock,
                       f.policy, f.forecast_model_version
                FROM unnest(CAST(:stationIds AS varchar[])) AS s(station_id)
                CROSS JOIN LATERAL (SELECT base_at FROM forecast WHERE station_id = s.station_id
                                    ORDER BY base_at DESC LIMIT 1) AS last
                JOIN forecast f ON f.base_at = last.base_at AND f.station_id = s.station_id
                ORDER BY f.station_id, f.horizon_min
                """).param("stationIds", stationIds.toArray(String[]::new)).query(rs -> {
            String stationId = rs.getString("station_id");
            StationForecast forecast = latest.get(stationId);
            if (forecast == null) {
                forecast = new StationForecast(rs.getObject("base_at", OffsetDateTime.class), new ArrayList<>());
                latest.put(stationId, forecast);
            }
            forecast.horizons()
                    .add(new Forecast(
                            stationId,
                            rs.getInt("horizon_min"),
                            rs.getBigDecimal("expected_rent"),
                            rs.getBigDecimal("expected_return"),
                            rs.getBigDecimal("expected_stock"),
                            rs.getString("policy"),
                            rs.getString("forecast_model_version")));
        });
        return latest;
    }
}
