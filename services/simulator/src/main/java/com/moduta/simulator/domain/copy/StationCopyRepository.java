package com.moduta.simulator.domain.copy;

import com.moduta.simulator.domain.device.StationSpace;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여소 사본(ERD 3.10). */
@Repository
@RequiredArgsConstructor
public class StationCopyRepository {

    private final JdbcClient jdbc;

    /**
     * 더 큰 버전일 때만 사본을 바꾼다.
     *
     * @return 바뀐 행 수. 0이면 이미 같거나 더 새 값이 있다
     */
    public int upsertIfNewer(StationSnapshot station) {
        return jdbc.sql("""
                INSERT INTO station_copy
                    (station_id, tenant_id, latitude, longitude, status, capacity, station_version)
                VALUES (:stationId, :tenantId, :latitude, :longitude, :status, :capacity, :version)
                ON CONFLICT (station_id) DO UPDATE
                SET latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, status = EXCLUDED.status,
                    capacity = EXCLUDED.capacity, station_version = EXCLUDED.station_version
                WHERE station_copy.station_version < EXCLUDED.station_version
                """)
                .param("stationId", station.stationId())
                .param("tenantId", station.tenantId())
                .param("latitude", station.latitude())
                .param("longitude", station.longitude())
                .param("status", station.status())
                .param("capacity", station.capacity())
                .param("version", station.version())
                .update();
    }

    /** 사본에 있는 대여소의 버전 */
    public Map<String, Long> findVersions(Collection<String> stationIds) {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT station_id, station_version FROM station_copy WHERE station_id = ANY(:stationIds)")
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(rs -> {
                    versions.put(rs.getString("station_id"), rs.getLong("station_version"));
                });
        return versions;
    }

    /**
     * 놓을 대여소를 번호순으로 잡는다. 일괄 놓기가 놓인 수를 세는 동안에는 기다린다.
     *
     * @return 사본에 있어서 잡은 대여소
     */
    public List<String> lockForPlacement(Collection<String> stationIds) {
        return jdbc.sql("""
                SELECT station_id FROM station_copy
                WHERE station_id = ANY(:stationIds)
                ORDER BY station_id
                FOR KEY SHARE
                """)
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(String.class)
                .list();
    }

    /** 그 지자체의 운영 대여소를 번호순으로 모두 잡는다. */
    public List<String> lockOperating(String tenantId) {
        return jdbc.sql("""
                SELECT station_id FROM station_copy
                WHERE tenant_id = :tenantId AND status = 'OPERATING'
                ORDER BY station_id
                FOR UPDATE
                """).param("tenantId", tenantId).query(String.class).list();
    }

    /**
     * 대여소마다 지금 놓인 수를 센다. {@link #lockOperating}으로 잡은 뒤에 센다. 잡기 전에 세면 함께 놓는 요청의 결과를 놓친다.
     *
     * @param now 놓을 단말까지 잡은 뒤에 읽은 DB 시각. 도착 시각이 지난 단말은 아직 확정하지 않았어도 놓인 것으로 센다
     */
    public List<StationSpace> findSpaces(Collection<String> stationIds, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT s.station_id, s.capacity,
                       (SELECT count(*) FROM virtual_location l
                        WHERE l.location_type = 'STATION' AND l.station_id = s.station_id)
                           + COALESCE(a.arrived_count, 0) AS placed_count
                FROM station_copy s
                LEFT JOIN (SELECT move_to_station_id, count(*) AS arrived_count FROM virtual_location
                           WHERE location_type = 'MOVING' AND move_arrive_at <= :now
                           GROUP BY move_to_station_id) a ON a.move_to_station_id = s.station_id
                WHERE s.station_id = ANY(:stationIds) AND s.status = 'OPERATING'
                """)
                .param("stationIds", stationIds.toArray(String[]::new))
                .param("now", now)
                .query((rs, row) ->
                        new StationSpace(rs.getString("station_id"), rs.getInt("capacity"), rs.getInt("placed_count")))
                .list();
    }
}
