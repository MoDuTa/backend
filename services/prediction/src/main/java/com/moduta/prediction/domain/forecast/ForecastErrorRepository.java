package com.moduta.prediction.domain.forecast;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 예측값과 실제 값의 차이(ERD 3.20). 한 번 남긴 오차는 고치지 않는다. */
@Repository
@RequiredArgsConstructor
public class ForecastErrorRepository {

    private final JdbcClient jdbc;

    /**
     * 구간이 끝났는데 오차가 없는 예측값의 회차. 이른 것부터
     *
     * <p>한 회차의 같은 구간은 모든 대여소의 오차를 한 트랜잭션에서 남기므로 회차마다 대여소 하나만 본다. 보존하는 90일 치 예측값을 10분마다 다 읽지 않으려는
     * 것이다.
     *
     * @param collectStartedAt 이보다 앞선 회차는 실제 건수를 셀 수 없어 뺀다(D-PRD-20)
     * @param dueAt 이 시각까지 끝난 구간을 고른다
     */
    public List<OffsetDateTime> findDueRounds(OffsetDateTime collectStartedAt, OffsetDateTime dueAt) {
        return jdbc.sql("""
                SELECT c.base_at
                FROM refresh_call c
                CROSS JOIN LATERAL (SELECT station_id FROM forecast WHERE base_at = c.base_at LIMIT 1) sample
                WHERE c.api_type = 'FORECAST' AND c.status = 'SUCCEEDED'
                  AND c.base_at >= :collectStartedAt AND c.base_at < :dueAt
                  AND EXISTS (
                      SELECT 1 FROM forecast f
                      WHERE f.base_at = c.base_at AND f.station_id = sample.station_id AND f.horizon_end_at <= :dueAt
                        AND NOT EXISTS (
                            SELECT 1 FROM forecast_error e
                            WHERE e.base_at = f.base_at AND e.station_id = f.station_id
                              AND e.horizon_min = f.horizon_min))
                ORDER BY c.base_at
                """)
                .param("collectStartedAt", collectStartedAt)
                .param("dueAt", dueAt)
                .query(OffsetDateTime.class)
                .list();
    }

    /**
     * 날짜·구간·버전·산출 범위마다 오차의 절댓값을 더한다.
     *
     * @param excludeIntervened 구간에 마일리지 지급, 미완료 배치·수거, 재배치가 있던 것을 합에서 뺀다
     */
    public List<ForecastErrorTotal> sum(ForecastFilter filter, boolean excludeIntervened) {
        String used = excludeIntervened ? "NOT (is_mileage_on OR is_truck_pending OR truck_net_change <> 0)" : "true";
        return jdbc.sql("""
                SELECT CAST(base_at AT TIME ZONE 'Asia/Seoul' AS date) AS base_date, horizon_min,
                       forecast_model_version, calc_scope, count(*) AS stored_count,
                       count(*) FILTER (WHERE %1$s) AS used_count,
                       coalesce(sum(abs(rent_error)) FILTER (WHERE %1$s), 0) AS rent_sum,
                       coalesce(sum(abs(return_error)) FILTER (WHERE %1$s), 0) AS return_sum,
                       count(stock_error) FILTER (WHERE %1$s) AS stock_count,
                       coalesce(sum(abs(stock_error)) FILTER (WHERE %1$s), 0) AS stock_sum
                FROM forecast_error
                """.formatted(used) + filter.where() + " GROUP BY 1, 2, 3, 4")
                .params(filter.params())
                .query((rs, row) -> new ForecastErrorTotal(
                        rs.getObject("base_date", LocalDate.class),
                        rs.getInt("horizon_min"),
                        rs.getString("forecast_model_version"),
                        rs.getString("calc_scope"),
                        rs.getLong("stored_count"),
                        new ErrorSum(
                                rs.getLong("used_count"),
                                rs.getBigDecimal("rent_sum"),
                                rs.getBigDecimal("return_sum"),
                                rs.getLong("stock_count"),
                                rs.getBigDecimal("stock_sum"))))
                .list();
    }

    /**
     * 회차 하나에서 끝난 구간의 오차를 남긴다(R-PRD-07). 실제 건수와 재고는 구간의 끝(제외)까지다.
     *
     * <p>마일리지 정책은 회차의 10분 안에서만 유효하고 구간은 그 배수이므로, 구간 안의 회차에 지급을 켠 정책이 있으면 겹친 것이다.
     */
    public int saveDue(OffsetDateTime baseAt, OffsetDateTime dueAt, OffsetDateTime evaluatedAt) {
        return jdbc.sql("""
                WITH due AS (
                    SELECT * FROM forecast WHERE base_at = :baseAt AND horizon_end_at <= :dueAt
                ), paid AS (
                    SELECT station_id, min(base_at) AS first_at
                    FROM mileage_policy
                    WHERE base_at >= :baseAt AND base_at < (SELECT max(horizon_end_at) FROM due)
                      AND (is_rent_paid OR is_return_paid)
                    GROUP BY station_id
                ), pending AS (
                    SELECT s.station_id, min(s.base_at) AS first_at
                    FROM ops_snapshot o
                    JOIN ops_snapshot_station s ON s.center_id = o.center_id AND s.base_at = o.base_at
                    WHERE o.base_at >= :baseAt AND o.base_at < (SELECT max(horizon_end_at) FROM due)
                      AND NOT o.is_stale AND (s.pending_deploy_qty > 0 OR s.pending_collect_qty > 0)
                    GROUP BY s.station_id
                )
                INSERT INTO forecast_error
                    (base_at, station_id, horizon_min, forecast_model_version, calc_scope,
                     actual_rent, actual_return, actual_stock, rent_error, return_error, stock_error,
                     is_mileage_on, is_truck_pending, truck_net_change, evaluated_at)
                SELECT f.base_at, f.station_id, f.horizon_min, f.forecast_model_version,
                       CASE WHEN stock.stock_count IS NULL THEN 'USAGE_ONLY' ELSE 'ALL' END,
                       rent.count, giveback.count, stock.stock_count,
                       f.expected_rent - rent.count, f.expected_return - giveback.count,
                       f.expected_stock - stock.stock_count,
                       coalesce(paid.first_at < f.horizon_end_at, false),
                       coalesce(pending.first_at < f.horizon_end_at, false),
                       truck.net_change, :evaluatedAt
                FROM due f
                CROSS JOIN LATERAL (
                    SELECT count(*) AS count FROM usage_event u
                    WHERE u.station_id = f.station_id AND u.usage_type = 'RENT'
                      AND u.occurred_at >= f.base_at AND u.occurred_at < f.horizon_end_at) rent
                CROSS JOIN LATERAL (
                    SELECT count(*) AS count FROM usage_event u
                    WHERE u.station_id = f.station_id AND u.usage_type = 'RETURN'
                      AND u.occurred_at >= f.base_at AND u.occurred_at < f.horizon_end_at) giveback
                CROSS JOIN LATERAL (
                    SELECT coalesce(sum(r.deployed_qty - r.collected_qty), 0) AS net_change FROM relocation_done r
                    WHERE r.station_id = f.station_id
                      AND r.completed_at >= f.base_at AND r.completed_at < f.horizon_end_at) truck
                LEFT JOIN LATERAL (
                    SELECT h.stock_count FROM stock_history h
                    WHERE h.station_id = f.station_id AND h.changed_at < f.horizon_end_at
                    ORDER BY h.stock_seq DESC LIMIT 1) stock ON true
                LEFT JOIN paid ON paid.station_id = f.station_id
                LEFT JOIN pending ON pending.station_id = f.station_id
                ON CONFLICT (base_at, station_id, horizon_min) DO NOTHING
                """)
                .param("baseAt", baseAt)
                .param("dueAt", dueAt)
                .param("evaluatedAt", evaluatedAt)
                .update();
    }
}
