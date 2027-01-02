package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 센터별 재배치 계획과 대여소별 재고 기준(ERD 3.13·3.14). */
@Repository
@RequiredArgsConstructor
public class RelocationPlanRepository {

    private final JdbcClient jdbc;

    /**
     * 받은 계획을 넣는다. 저장한 계획은 고치지 않는다.
     *
     * @param initialTargetUntil 초기 트럭 목표를 쓸 수 있는 마지막(제외)
     * @param isRecovery 정기 2시간 경계가 아닌 회차에 받았는지
     */
    public void save(
            OffsetDateTime baseAt, RelocationPlan plan, OffsetDateTime initialTargetUntil, boolean isRecovery) {
        jdbc.sql("""
                INSERT INTO relocation_plan
                    (center_id, plan_id, base_at, valid_from, valid_until, initial_target_until, is_recovery)
                VALUES (:centerId, :planId, :baseAt, :validFrom, :validUntil, :initialTargetUntil, :isRecovery)
                """)
                .param("centerId", plan.centerId())
                .param("planId", plan.planId())
                .param("baseAt", baseAt)
                .param("validFrom", plan.validFrom())
                .param("validUntil", plan.validUntil())
                .param("initialTargetUntil", initialTargetUntil)
                .param("isRecovery", isRecovery)
                .update();
        saveStations(plan);
    }

    private void saveStations(RelocationPlan plan) {
        List<StockStandard> standards = plan.standards();
        Map<String, TruckGoal> goals = plan.goalsByStation();
        List<@Nullable TruckGoal> goalRows = new ArrayList<>();
        standards.forEach(standard -> goalRows.add(goals.get(standard.stationId())));
        TruckGoalColumns columns = TruckGoalColumns.of(goalRows);
        jdbc.sql("""
                INSERT INTO relocation_plan_station
                    (center_id, plan_id, station_id, min_stock, optimal_stock, max_stock, direction,
                     truck_target_stock, policy, policy_version, policy_reason, intervention_percent)
                SELECT :centerId, :planId, s.*
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:minStocks AS integer[]),
                            CAST(:optimalStocks AS integer[]), CAST(:maxStocks AS integer[]),
                            CAST(:directions AS varchar[]), CAST(:targetStocks AS integer[]),
                            CAST(:policies AS varchar[]), CAST(:policyVersions AS varchar[]),
                            CAST(:policyReasons AS varchar[]), CAST(:interventionPercents AS integer[])) AS s
                """)
                .param("centerId", plan.centerId())
                .param("planId", plan.planId())
                .param(
                        "stationIds",
                        standards.stream().map(StockStandard::stationId).toArray(String[]::new))
                .param(
                        "minStocks",
                        standards.stream().map(StockStandard::minStock).toArray(Integer[]::new))
                .param(
                        "optimalStocks",
                        standards.stream().map(StockStandard::optimalStock).toArray(Integer[]::new))
                .param(
                        "maxStocks",
                        standards.stream().map(StockStandard::maxStock).toArray(Integer[]::new))
                .params(columns.toParams())
                .update();
    }

    /** 센터마다 {@code at}에 유효한 지금 계획. 유효한 계획이 없는 센터는 들어 있지 않다. */
    public Map<String, CurrentPlan> findCurrent(OffsetDateTime at) {
        Map<String, CurrentPlan> plans = new LinkedHashMap<>();
        jdbc.sql("""
                SELECT p.center_id, p.plan_id, p.valid_from, p.valid_until,
                       s.station_id, s.min_stock, s.optimal_stock, s.max_stock
                FROM center_plan_state c
                JOIN relocation_plan p ON p.center_id = c.center_id AND p.plan_id = c.plan_id
                JOIN relocation_plan_station s ON s.center_id = p.center_id AND s.plan_id = p.plan_id
                WHERE p.valid_from <= :at AND p.valid_until > :at
                ORDER BY p.center_id, s.station_id
                """).param("at", at).query(rs -> {
            String centerId = rs.getString("center_id");
            CurrentPlan plan = plans.get(centerId);
            if (plan == null) {
                plan = new CurrentPlan(
                        centerId,
                        rs.getString("plan_id"),
                        rs.getObject("valid_from", OffsetDateTime.class),
                        rs.getObject("valid_until", OffsetDateTime.class),
                        new ArrayList<>());
                plans.put(centerId, plan);
            }
            plan.standards()
                    .add(new StockStandard(
                            rs.getString("station_id"),
                            rs.getInt("min_stock"),
                            rs.getInt("optimal_stock"),
                            rs.getInt("max_stock")));
        });
        return plans;
    }

    /**
     * 유효한 지금 계획에, 담당 센터가 다른 센터로 바뀌었거나 거치대 수가 최대 재고보다 작아진 대여소가 있는지. 담당 센터가 비게 된 대여소는 요청에서 빠지므로
     * 보지 않는다.
     */
    public boolean hasOutdatedStation(OffsetDateTime at) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM center_plan_state c
                    JOIN relocation_plan p ON p.center_id = c.center_id AND p.plan_id = c.plan_id
                    JOIN relocation_plan_station s ON s.center_id = p.center_id AND s.plan_id = p.plan_id
                    JOIN station_copy t ON t.station_id = s.station_id
                    WHERE p.valid_from <= :at AND p.valid_until > :at
                      AND (t.center_id <> p.center_id OR t.rack_count < s.max_stock))
                """).param("at", at).query(Boolean.class).single();
    }

    /** 계획에 든 대여소 전부를 번호순으로 */
    public List<PlannedStation> findStations(CenterPlan plan) {
        return readStations(List.of(plan), null);
    }

    /** 고른 대여소 가운데 계획에 든 것 */
    public List<PlannedStation> findStations(List<CenterPlan> plans, Collection<String> stationIds) {
        return readStations(plans, stationIds.toArray(String[]::new));
    }

    private List<PlannedStation> readStations(List<CenterPlan> plans, String @Nullable [] stationIds) {
        return jdbc.sql("""
                SELECT s.center_id, s.station_id, s.min_stock, s.optimal_stock, s.max_stock,
                       CASE WHEN p.has_target THEN t.direction ELSE s.direction END AS direction,
                       CASE WHEN p.has_target THEN t.truck_target_stock ELSE s.truck_target_stock END
                           AS truck_target_stock,
                       CASE WHEN p.has_target THEN t.policy_reason ELSE s.policy_reason END AS policy_reason
                FROM unnest(CAST(:centerIds AS varchar[]), CAST(:planIds AS varchar[]),
                            CAST(:hasTargets AS boolean[]), CAST(:targetBaseAts AS timestamptz[]))
                    AS p(center_id, plan_id, has_target, target_base_at)
                JOIN relocation_plan_station s ON s.center_id = p.center_id AND s.plan_id = p.plan_id
                LEFT JOIN truck_target_station t
                    ON p.has_target AND t.center_id = p.center_id AND t.base_at = p.target_base_at
                       AND t.station_id = s.station_id
                WHERE CAST(:stationIds AS varchar[]) IS NULL OR s.station_id = ANY (CAST(:stationIds AS varchar[]))
                ORDER BY s.station_id
                """)
                .param("centerIds", plans.stream().map(CenterPlan::centerId).toArray(String[]::new))
                .param("planIds", plans.stream().map(CenterPlan::planId).toArray(String[]::new))
                .param(
                        "hasTargets",
                        plans.stream()
                                .map(plan -> plan.targetSource() == TargetSource.TARGET)
                                .toArray(Boolean[]::new))
                .param(
                        "targetBaseAts",
                        plans.stream()
                                .map(plan -> plan.targetBaseAt().toString())
                                .toArray(String[]::new))
                .param("stationIds", stationIds)
                .query((rs, row) -> {
                    String direction = rs.getString("direction");
                    return new PlannedStation(
                            rs.getString("center_id"),
                            new StockStandard(
                                    rs.getString("station_id"),
                                    rs.getInt("min_stock"),
                                    rs.getInt("optimal_stock"),
                                    rs.getInt("max_stock")),
                            direction == null ? null : Direction.valueOf(direction),
                            rs.getObject("truck_target_stock", Integer.class),
                            rs.getString("policy_reason"));
                })
                .list();
    }
}
