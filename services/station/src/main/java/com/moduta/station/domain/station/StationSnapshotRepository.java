package com.moduta.station.domain.station;

import static com.moduta.station.domain.StationErrorCode.STN_SNAPSHOT_UNAVAILABLE;

import com.moduta.common.core.error.BusinessException;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-11 사본 대조용 조회. 지점·같은 버전의 이력·현재 비콘을 한 SQL 문으로 읽는다. */
@Slf4j
@Repository
@RequiredArgsConstructor
public class StationSnapshotRepository {
    private final JdbcClient jdbc;

    public record Version(String stationId, long stationVersion) {}

    public record Snapshot(
            String tenantId,
            String stationId,
            long stationVersion,
            String stationName,
            OffsetDateTime changedAt,
            String districtCode,
            String adminDongCode,
            BigDecimal latitude,
            BigDecimal longitude,
            int rackCount,
            String status,
            List<String> beaconIds) {}

    // 이력이 없는 지점도 결과에 남겨 전체 조회를 실패시킨다. 비콘은 설치 지점별로 모두 반환한다.
    private static final String DETAILS = """
            SELECT s.station_id, s.station_version, s.station_name, c.changed_at,
                   s.district_code, s.admin_dong_code, s.latitude, s.longitude, s.rack_count, s.status,
                   ARRAY(SELECT b.beacon_id FROM beacon b
                          WHERE b.station_id = s.station_id AND b.removed_at IS NULL
                          ORDER BY b.beacon_id) AS beacon_ids
              FROM station s
              LEFT JOIN station_change c ON c.station_id = s.station_id AND c.station_version = s.station_version
            """;

    public List<Version> versions(@Nullable String after, int limit) {
        return read(() -> jdbc.sql("""
                SELECT station_id, station_version FROM station
                 WHERE station_id > :after ORDER BY station_id LIMIT :limit
                """)
                .param("after", after == null ? "" : after)
                .param("limit", limit)
                .query(Version.class)
                .list());
    }

    public List<Snapshot> byStations(List<String> ids) {
        if (ids.isEmpty()) return List.of();
        return read(() -> jdbc.sql(DETAILS + " WHERE s.station_id IN (:ids) ORDER BY s.station_id")
                .param("ids", ids)
                .query(StationSnapshotRepository::snapshot)
                .list());
    }

    public List<Snapshot> byInstalledBeacon(String beaconId) {
        return read(() -> jdbc.sql(DETAILS + """
                WHERE s.station_id = (SELECT station_id FROM beacon
                                       WHERE beacon_id = :beaconId AND removed_at IS NULL)
                """)
                .param("beaconId", beaconId)
                .query(StationSnapshotRepository::snapshot)
                .list());
    }

    private static Snapshot snapshot(ResultSet rs, int row) throws SQLException {
        OffsetDateTime changedAt = rs.getObject("changed_at", OffsetDateTime.class);
        if (changedAt == null) throw new BusinessException(STN_SNAPSHOT_UNAVAILABLE);
        String id = rs.getString("station_id");
        return new Snapshot(
                id.substring(0, 3),
                id,
                rs.getLong("station_version"),
                rs.getString("station_name"),
                changedAt.withOffsetSameInstant(ZoneOffset.ofHours(9)),
                rs.getString("district_code"),
                rs.getString("admin_dong_code"),
                rs.getBigDecimal("latitude"),
                rs.getBigDecimal("longitude"),
                rs.getInt("rack_count"),
                rs.getString("status"),
                List.of((String[]) rs.getArray("beacon_ids").getArray()));
    }

    private static <T> List<T> read(Supplier<List<T>> query) {
        try {
            return query.get();
        } catch (DataAccessException failure) {
            log.warn("대여소 사본 대조용 원본 조회 실패", failure);
            throw new BusinessException(STN_SNAPSHOT_UNAVAILABLE);
        }
    }
}
