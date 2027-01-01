package com.moduta.prediction.domain.forecast;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 받은 대여소별 예측값(ERD 3.19). 한 대여소의 세 구간은 함께 넣는다. */
@Repository
@RequiredArgsConstructor
public class ForecastRepository {

    private static final int FETCH_SIZE = 2_000;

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

    /** 구간·버전마다 예측값을 센다. {@code now}에 끝나지 않은 구간은 따로 센다. */
    public List<ForecastTotal> count(ForecastFilter filter, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT horizon_min, forecast_model_version, count(*) AS forecast_count,
                       count(*) FILTER (WHERE horizon_end_at > :now) AS pending_count
                FROM forecast
                """ + filter.where() + " GROUP BY 1, 2")
                .params(filter.params())
                .param("now", now)
                .query((rs, row) -> new ForecastTotal(
                        rs.getInt("horizon_min"),
                        rs.getString("forecast_model_version"),
                        rs.getLong("forecast_count"),
                        rs.getLong("pending_count")))
                .list();
    }

    /**
     * 예측값마다 오차를 이어 회차, 대여소, 구간 순으로 넘긴다(F-PRD-08). 하루 치가 100만 줄을 넘으므로 나눠 읽는다. 트랜잭션 안에서 불러야 나눠 읽는다.
     */
    public void readWithErrors(OffsetDateTime from, OffsetDateTime until, Consumer<ForecastErrorRow> reader) {
        jdbc.sql("""
                SELECT f.station_id, f.base_at, f.horizon_min, f.forecast_model_version,
                       f.expected_rent, f.expected_return, f.expected_stock,
                       e.actual_rent, e.actual_return, e.actual_stock, e.truck_net_change, e.is_mileage_on
                FROM forecast f
                LEFT JOIN forecast_error e
                  ON e.base_at = f.base_at AND e.station_id = f.station_id AND e.horizon_min = f.horizon_min
                WHERE f.base_at >= :from AND f.base_at < :until
                ORDER BY f.base_at, f.station_id, f.horizon_min
                """)
                .param("from", from)
                .param("until", until)
                .withFetchSize(FETCH_SIZE)
                .query(rs -> {
                    reader.accept(new ForecastErrorRow(
                            rs.getString("station_id"),
                            rs.getObject("base_at", OffsetDateTime.class),
                            rs.getInt("horizon_min"),
                            rs.getString("forecast_model_version"),
                            rs.getBigDecimal("expected_rent"),
                            rs.getBigDecimal("expected_return"),
                            rs.getBigDecimal("expected_stock"),
                            rs.getObject("actual_rent", Integer.class),
                            rs.getObject("actual_return", Integer.class),
                            rs.getObject("actual_stock", Integer.class),
                            rs.getObject("truck_net_change", Integer.class),
                            rs.getObject("is_mileage_on", Boolean.class)));
                });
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
