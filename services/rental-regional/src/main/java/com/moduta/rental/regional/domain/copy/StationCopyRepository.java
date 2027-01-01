package com.moduta.rental.regional.domain.copy;

import com.moduta.rental.regional.domain.device.Position;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여소 사본과 그 대여소의 비콘(ERD 3.26, 3.27). */
@Repository
@RequiredArgsConstructor
public class StationCopyRepository {

    private static final String UPSERT = """
            INSERT INTO station_copy (station_id, station_version, latitude, longitude, status)
            VALUES (:stationId, :version, :latitude, :longitude, :status)
            ON CONFLICT (station_id) DO UPDATE
            SET station_version = EXCLUDED.station_version, latitude = EXCLUDED.latitude,
                longitude = EXCLUDED.longitude, status = EXCLUDED.status
            WHERE station_copy.station_version %s EXCLUDED.station_version
            """;

    private final JdbcClient jdbc;

    /** 처음 받았거나 더 큰 버전일 때만 바꾼다. 0이면 이미 같거나 더 새 값이 있다. */
    public int upsertIfNewer(StationSnapshot station) {
        return upsert(UPSERT.formatted("<"), station);
    }

    /** 같은 버전도 다시 쓴다. 원본에 방금 물은 값에만 쓴다(D-RNT-180). */
    public int upsertIfNotOlder(StationSnapshot station) {
        return upsert(UPSERT.formatted("<="), station);
    }

    /**
     * 그 대여소의 비콘을 받은 목록과 같게 맞춘다. 다른 대여소에 붙어 있던 비콘은 이 대여소로 옮긴다.
     *
     * <p>비콘을 맞바꾼 두 대여소를 함께 반영하면 서로의 행을 기다리므로, 비콘 사본은 한 번에 한 대여소씩 바꾼다. 읽는 쪽은 막지 않는다.
     *
     * @return 다른 대여소에서 옮긴 비콘
     */
    public List<String> replaceBeacons(StationSnapshot station) {
        String[] beaconIds = station.beaconIds().toArray(String[]::new);
        jdbc.sql("LOCK TABLE station_beacon_copy IN SHARE ROW EXCLUSIVE MODE").update();
        jdbc.sql("DELETE FROM station_beacon_copy WHERE station_id = :stationId AND beacon_id <> ALL(:beaconIds)")
                .param("stationId", station.stationId())
                .param("beaconIds", beaconIds)
                .update();
        List<String> movedBeaconIds = jdbc.sql("""
                SELECT beacon_id FROM station_beacon_copy
                WHERE beacon_id = ANY(:beaconIds) AND station_id <> :stationId
                """)
                .param("stationId", station.stationId())
                .param("beaconIds", beaconIds)
                .query(String.class)
                .list();
        jdbc.sql("""
                INSERT INTO station_beacon_copy (beacon_id, station_id)
                SELECT beacon_id, :stationId FROM unnest(:beaconIds) AS beacon_id
                ON CONFLICT (beacon_id) DO UPDATE SET station_id = EXCLUDED.station_id
                WHERE station_beacon_copy.station_id <> EXCLUDED.station_id
                """)
                .param("stationId", station.stationId())
                .param("beaconIds", beaconIds)
                .update();
        return movedBeaconIds;
    }

    /** 비콘이 설치된 대여소. 모르는 비콘이면 비어 있다. */
    public Optional<BeaconStation> findByBeacon(String beaconId) {
        return jdbc.sql("""
                SELECT s.station_id, s.status, s.latitude, s.longitude
                FROM station_beacon_copy b JOIN station_copy s ON s.station_id = b.station_id
                WHERE b.beacon_id = :beaconId
                """)
                .param("beaconId", beaconId)
                .query((rs, row) -> new BeaconStation(
                        rs.getString("station_id"),
                        rs.getString("status"),
                        new Position(rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"))))
                .optional();
    }

    /** 대여소의 운영 상태. 사본에 없는 대여소면 비어 있다. */
    public Optional<String> findStatus(String stationId) {
        return jdbc.sql("SELECT status FROM station_copy WHERE station_id = :stationId")
                .param("stationId", stationId)
                .query(String.class)
                .optional();
    }

    public OperatingStations findOperating() {
        return new OperatingStations(jdbc.sql(
                        "SELECT station_id, latitude, longitude FROM station_copy WHERE status = 'OPERATING'")
                .query((rs, row) -> new OperatingStations.Station(
                        rs.getString("station_id"),
                        new Position(rs.getBigDecimal("latitude"), rs.getBigDecimal("longitude"))))
                .list());
    }

    /** 사본에 있는 모든 대여소의 버전 */
    public Map<String, Long> findVersions() {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT station_id, station_version FROM station_copy").query(rs -> {
            versions.put(rs.getString("station_id"), rs.getLong("station_version"));
        });
        return versions;
    }

    private int upsert(String sql, StationSnapshot station) {
        return jdbc.sql(sql)
                .param("stationId", station.stationId())
                .param("version", station.version())
                .param("latitude", station.latitude())
                .param("longitude", station.longitude())
                .param("status", station.status())
                .update();
    }
}
