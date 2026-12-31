package com.moduta.simulator.domain.copy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 비콘(ERD 3.11). */
@Repository
@RequiredArgsConstructor
public class VirtualBeaconRepository {

    private final JdbcClient jdbc;

    /** 대여소의 비콘을 목록과 같게 맞춘다. 대여소 사본이 바뀐 트랜잭션에서만 부른다. */
    public void replaceInstalled(StationSnapshot station, OffsetDateTime now) {
        String[] beaconIds = station.beaconIds().toArray(String[]::new);
        jdbc.sql("""
                INSERT INTO virtual_beacon (beacon_id, tenant_id, station_id, status, station_version)
                SELECT b.beacon_id, :tenantId, :stationId, 'INSTALLED', :version
                FROM unnest(CAST(:beaconIds AS text[])) AS b(beacon_id)
                ON CONFLICT (beacon_id) DO UPDATE
                SET station_id = EXCLUDED.station_id, status = 'INSTALLED', removed_at = NULL,
                    station_version = EXCLUDED.station_version
                WHERE virtual_beacon.station_version < EXCLUDED.station_version
                """)
                .param("tenantId", station.tenantId())
                .param("stationId", station.stationId())
                .param("version", station.version())
                .param("beaconIds", beaconIds)
                .update();
        jdbc.sql("""
                UPDATE virtual_beacon SET status = 'REMOVED', removed_at = :now, station_version = :version
                WHERE station_id = :stationId AND status = 'INSTALLED' AND beacon_id <> ALL(CAST(:beaconIds AS text[]))
                """)
                .param("now", now)
                .param("version", station.version())
                .param("stationId", station.stationId())
                .param("beaconIds", beaconIds)
                .update();
    }

    /** 그 대여소에 설치되어 있고 꺼짐 재현이 켜지지 않은 비콘(S2 E1). 식별번호가 작은 것부터다. */
    public List<BeaconStatus> findAudible(String stationId) {
        return jdbc.sql("""
                SELECT b.beacon_id, b.tenant_id, b.station_id, b.status FROM virtual_beacon b
                WHERE b.station_id = :stationId AND b.status = 'INSTALLED'
                  AND NOT EXISTS (
                      SELECT 1 FROM anomaly_setting a
                      WHERE a.target_type = 'BEACON' AND a.target_id = b.beacon_id AND a.anomaly_type = 'BEACON_OFF')
                ORDER BY b.beacon_id
                """)
                .param("stationId", stationId)
                .query((rs, row) -> toStatus(rs))
                .list();
    }

    /** 철거한 비콘도 센다. */
    public int countByIds(Collection<String> beaconIds) {
        return jdbc.sql("SELECT count(*) FROM virtual_beacon WHERE beacon_id = ANY(:ids)")
                .param("ids", beaconIds.toArray(String[]::new))
                .query(Integer.class)
                .single();
    }

    /** 고정 비콘 식별번호 순서로 읽는다(API-SIM-08). null인 조건은 보지 않는다. */
    public List<BeaconStatus> findStatuses(
            @Nullable String tenantId, @Nullable String stationId, @Nullable String afterBeaconId, int limit) {
        return jdbc.sql("""
                SELECT beacon_id, tenant_id, station_id, status FROM virtual_beacon
                WHERE (CAST(:tenantId AS text) IS NULL OR tenant_id = :tenantId)
                  AND (CAST(:stationId AS text) IS NULL OR station_id = :stationId)
                  AND (CAST(:after AS text) IS NULL OR beacon_id > :after)
                ORDER BY beacon_id
                LIMIT :limit
                """)
                .param("tenantId", tenantId)
                .param("stationId", stationId)
                .param("after", afterBeaconId)
                .param("limit", limit)
                .query((rs, row) -> toStatus(rs))
                .list();
    }

    private static BeaconStatus toStatus(ResultSet rs) throws SQLException {
        return new BeaconStatus(
                rs.getString("beacon_id"),
                rs.getString("tenant_id"),
                rs.getString("station_id"),
                rs.getString("status"));
    }
}
