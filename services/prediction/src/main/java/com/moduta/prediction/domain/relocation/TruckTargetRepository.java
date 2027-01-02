package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 받은 센터별 트럭 목표(ERD 3.15·3.16). */
@Repository
@RequiredArgsConstructor
public class TruckTargetRepository {

    private final JdbcClient jdbc;

    public void save(
            OffsetDateTime baseAt, CenterTargets targets, OffsetDateTime validFrom, OffsetDateTime validUntil) {
        jdbc.sql("""
                INSERT INTO truck_target (center_id, base_at, plan_id, valid_from, valid_until)
                VALUES (:centerId, :baseAt, :planId, :validFrom, :validUntil)
                """)
                .param("centerId", targets.centerId())
                .param("baseAt", baseAt)
                .param("planId", targets.planId())
                .param("validFrom", validFrom)
                .param("validUntil", validUntil)
                .update();
        jdbc.sql("""
                INSERT INTO truck_target_station
                    (center_id, base_at, plan_id, station_id, direction, truck_target_stock, policy, policy_version,
                     policy_reason, intervention_percent)
                SELECT :centerId, :baseAt, :planId, s.*
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:directions AS varchar[]),
                            CAST(:targetStocks AS integer[]), CAST(:policies AS varchar[]),
                            CAST(:policyVersions AS varchar[]), CAST(:policyReasons AS varchar[]),
                            CAST(:interventionPercents AS integer[])) AS s
                """)
                .param("centerId", targets.centerId())
                .param("baseAt", baseAt)
                .param("planId", targets.planId())
                .param(
                        "stationIds",
                        targets.goals().stream().map(TruckGoal::stationId).toArray(String[]::new))
                .params(TruckGoalColumns.of(targets.goals()).toParams())
                .update();
    }
}
