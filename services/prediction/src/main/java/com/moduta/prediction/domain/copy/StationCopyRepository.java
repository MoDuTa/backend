package com.moduta.prediction.domain.copy;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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

    /** 예측 대상인 운영 대여소(R-PRD-01). 담당 센터를 모르는 대여소도 들어 있다. */
    public List<TargetStation> findTargets() {
        return jdbc.sql("""
                SELECT station_id, center_id, rack_count FROM station_copy WHERE status = 'OPERATING' ORDER BY station_id
                """).query(StationCopyRepository::target).list();
    }

    /** 담당 센터를 받은 값으로 맞춘다. 바뀐 대여소만 고친다(D-PRD-33). */
    public int updateCenters(Map<String, String> centerIdByStation) {
        return jdbc.sql("""
                UPDATE station_copy s SET center_id = v.center_id
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:centerIds AS varchar[])) AS v(station_id, center_id)
                WHERE s.station_id = v.station_id AND s.center_id IS DISTINCT FROM v.center_id
                """)
                .param("stationIds", centerIdByStation.keySet().toArray(String[]::new))
                .param("centerIds", centerIdByStation.values().toArray(String[]::new))
                .update();
    }

    /** 어느 센터의 목록에도 없는 운영 대여소의 담당 센터를 비운다. */
    public int clearCentersExcept(Set<String> stationIds) {
        return jdbc.sql("""
                UPDATE station_copy SET center_id = NULL
                WHERE status = 'OPERATING' AND center_id IS NOT NULL
                  AND station_id <> ALL (CAST(:stationIds AS varchar[]))
                """)
                .param("stationIds", stationIds.toArray(String[]::new))
                .update();
    }

    /** 공개 자료 번호를 받은 값으로 맞추고, 받은 것에 없는 대여소는 비운다. 바뀐 대여소만 고친다(F-PRD-08 3단계). */
    public int updateStationNos(Map<String, String> stationNoByStation) {
        return jdbc.sql("""
                UPDATE station_copy s SET station_no = v.station_no
                FROM station_copy c
                LEFT JOIN unnest(CAST(:stationIds AS varchar[]), CAST(:stationNos AS text[])) AS v(station_id, station_no)
                  ON v.station_id = c.station_id
                WHERE s.station_id = c.station_id AND s.station_no IS DISTINCT FROM v.station_no
                """)
                .param("stationIds", stationNoByStation.keySet().toArray(String[]::new))
                .param("stationNos", stationNoByStation.values().toArray(String[]::new))
                .update();
    }

    public boolean existsAny() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM station_copy)")
                .query(Boolean.class)
                .single();
    }

    public boolean existsUpdatedAfter(OffsetDateTime time) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM station_copy WHERE updated_at > :time)")
                .param("time", time)
                .query(Boolean.class)
                .single();
    }

    /** 폐쇄한 대여소까지 사본 전부를 번호순으로 */
    public List<StationMasterRow> findMasterRows() {
        return jdbc.sql("""
                SELECT station_id, station_name, latitude, longitude, rack_count, status = 'OPERATING' AS is_operating,
                       changed_at, center_id, station_no
                FROM station_copy ORDER BY station_id
                """)
                .query((rs, row) -> new StationMasterRow(
                        rs.getString("station_id"),
                        rs.getString("station_name"),
                        rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"),
                        rs.getInt("rack_count"),
                        rs.getBoolean("is_operating"),
                        rs.getObject("changed_at", OffsetDateTime.class),
                        rs.getString("center_id"),
                        rs.getString("station_no")))
                .list();
    }

    /** 사본에 있는 모든 대여소의 버전 */
    public Map<String, Long> findVersions() {
        Map<String, Long> versions = new HashMap<>();
        jdbc.sql("SELECT station_id, station_version FROM station_copy").query(rs -> {
            versions.put(rs.getString("station_id"), rs.getLong("station_version"));
        });
        return versions;
    }

    /** 고른 대여소 가운데 예측 대상인 운영 대여소 */
    public List<TargetStation> findTargets(Collection<String> stationIds) {
        return jdbc.sql("""
                SELECT station_id, center_id, rack_count FROM station_copy
                WHERE status = 'OPERATING' AND station_id = ANY (CAST(:stationIds AS varchar[]))
                """)
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(StationCopyRepository::target)
                .list();
    }

    /**
     * 예측 대상인 운영 대여소를 번호순으로 나눠 읽는다.
     *
     * @param after 앞쪽 마지막 대여소 번호. 첫 쪽이면 null
     */
    public List<TargetStation> findTargetsAfter(@Nullable String after, int limit) {
        return jdbc.sql("""
                SELECT station_id, center_id, rack_count FROM station_copy
                WHERE status = 'OPERATING' AND station_id > :after
                ORDER BY station_id LIMIT :limit
                """)
                .param("after", after == null ? "" : after)
                .param("limit", limit)
                .query(StationCopyRepository::target)
                .list();
    }

    private static TargetStation target(ResultSet rs, int row) throws SQLException {
        return new TargetStation(rs.getString("station_id"), rs.getString("center_id"), rs.getInt("rack_count"));
    }
}
