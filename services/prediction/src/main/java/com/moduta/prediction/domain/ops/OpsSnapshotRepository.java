package com.moduta.prediction.domain.ops;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 받은 센터별 운행 현황(ERD 3.11·3.12). */
@Repository
@RequiredArgsConstructor
public class OpsSnapshotRepository {

    private final JdbcClient jdbc;

    public void save(OffsetDateTime baseAt, OpsCenter center, OffsetDateTime receivedAt, boolean isStale) {
        jdbc.sql("""
                INSERT INTO ops_snapshot
                    (center_id, base_at, snapshot_at, received_at, is_stale, fieldops_plan_version,
                     active_vehicle_count, normal_load, broken_load, free_capacity, manual_recovery_vehicle_count)
                VALUES (:centerId, :baseAt, :snapshotAt, :receivedAt, :isStale, :planVersion,
                        :activeVehicleCount, :normalLoad, :brokenLoad, :freeCapacity, :manualRecoveryVehicleCount)
                """)
                .param("centerId", center.centerId())
                .param("baseAt", baseAt)
                .param("snapshotAt", center.statusAt())
                .param("receivedAt", receivedAt)
                .param("isStale", isStale)
                .param("planVersion", center.fieldopsPlanVersion())
                .param("activeVehicleCount", center.activeVehicleCount())
                .param("normalLoad", center.normalLoad())
                .param("brokenLoad", center.brokenLoad())
                .param("freeCapacity", center.freeCapacity())
                .param("manualRecoveryVehicleCount", center.manualRecoveryVehicleCount())
                .update();
        saveStations(baseAt, center.centerId(), center.stations());
    }

    private void saveStations(OffsetDateTime baseAt, String centerId, List<OpsCenter.OpsStation> stations) {
        jdbc.sql("""
                INSERT INTO ops_snapshot_station
                    (center_id, base_at, station_id, pending_deploy_qty, pending_collect_qty, is_working,
                     is_arrival_protected, next_arrival_at)
                SELECT :centerId, :baseAt, s.*
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:deployQtys AS integer[]),
                            CAST(:collectQtys AS integer[]), CAST(:workings AS boolean[]),
                            CAST(:protecteds AS boolean[]), CAST(:nextArrivalAts AS timestamptz[])) AS s
                """)
                .param("centerId", centerId)
                .param("baseAt", baseAt)
                .param(
                        "stationIds",
                        stations.stream().map(OpsCenter.OpsStation::stationId).toArray(String[]::new))
                .param(
                        "deployQtys",
                        stations.stream()
                                .map(OpsCenter.OpsStation::pendingDeployQty)
                                .toArray(Integer[]::new))
                .param(
                        "collectQtys",
                        stations.stream()
                                .map(OpsCenter.OpsStation::pendingCollectQty)
                                .toArray(Integer[]::new))
                .param(
                        "workings",
                        stations.stream().map(OpsCenter.OpsStation::isWorking).toArray(Boolean[]::new))
                .param(
                        "protecteds",
                        stations.stream()
                                .map(OpsCenter.OpsStation::isArrivalProtected)
                                .toArray(Boolean[]::new))
                .param(
                        "nextArrivalAts",
                        stations.stream()
                                .map(OpsCenter.OpsStation::nextArrivalAt)
                                .map(time -> time == null ? null : time.toString())
                                .toArray(String[]::new))
                .update();
    }
}
