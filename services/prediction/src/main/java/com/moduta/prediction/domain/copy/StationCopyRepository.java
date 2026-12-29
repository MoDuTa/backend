package com.moduta.prediction.domain.copy;

import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여소 사본(ERD 3.1). */
@Repository
@RequiredArgsConstructor
public class StationCopyRepository {

    private final JdbcClient jdbc;

    /**
     * 처음 받았거나 더 큰 버전일 때만 바꾼다. 0이면 이미 같거나 더 새 값이 있다.
     *
     * <p>담당 센터({@code center_id})와 공개 자료 번호({@code station_no})는 station의 값이 아니므로 넣지 않는다. 넣으면 대여소가 바뀔 때마다 지워진다.
     */
    public int upsertIfNewer(StationSnapshot station) {
        return jdbc.sql("""
                INSERT INTO station_copy
                    (station_id, station_version, station_name, changed_at, latitude, longitude, rack_count, status)
                VALUES (:stationId, :version, :name, :changedAt, :latitude, :longitude, :rackCount, :status)
                ON CONFLICT (station_id) DO UPDATE
                SET station_version = EXCLUDED.station_version, station_name = EXCLUDED.station_name,
                    changed_at = EXCLUDED.changed_at, latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude,
                    rack_count = EXCLUDED.rack_count, status = EXCLUDED.status
                WHERE station_copy.station_version < EXCLUDED.station_version
                """)
                .param("stationId", station.stationId())
                .param("version", station.version())
                .param("name", station.name())
                .param("changedAt", station.changedAt())
                .param("latitude", station.latitude())
                .param("longitude", station.longitude())
                .param("rackCount", station.rackCount())
                .param("status", station.status())
                .update();
    }

    /** 사본에 있는 모든 대여소의 버전 */
    public Map<String, Long> findVersions() {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT station_id, station_version FROM station_copy").query(rs -> {
            versions.put(rs.getString("station_id"), rs.getLong("station_version"));
        });
        return versions;
    }
}
