package com.moduta.simulator.domain.device;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 가상 위치(ERD 3.2). 단말 행을 잠근 뒤에 바꾼다. */
@Repository
@RequiredArgsConstructor
public class VirtualLocationRepository {

    /** 이동이 끝나면 될 위치 종류. 좌표로 옮겼으면 길 위다. */
    private static final String ARRIVED_TYPE = "CASE move_to_type WHEN 'POINT' THEN 'STREET' ELSE move_to_type END";

    /** 최근 인식 비콘을 비우는 갱신 */
    private static final String CLEAR_BEACON = """
                    own_beacon_id = NULL, own_beacon_seen_at = NULL, other_beacon_tenant_id = NULL,
                    other_beacon_id = NULL, other_beacon_seen_at = NULL
                    """;

    /** 이동 기록을 비우는 갱신 */
    private static final String CLEAR_MOVE = """
                    move_from_latitude = NULL, move_from_longitude = NULL, move_to_type = NULL,
                    move_to_station_id = NULL, move_to_latitude = NULL, move_to_longitude = NULL,
                    move_started_at = NULL, move_arrive_at = NULL, is_lock_on_arrival = false
                    """;

    /** 이동 기록과 최근 인식 비콘을 비우는 갱신. 옮긴 뒤에 옛 대여소의 비콘이 남지 않게 한다. */
    static final String CLEAR_MOVE_AND_BEACON = CLEAR_MOVE + "," + CLEAR_BEACON;

    /** 도착 시각이 지났는데 예약한 잠금을 아직 하지 않았는지. {@code virtual_location}과 {@code :now}가 있는 조회에 넣는다. */
    static final String IS_ARRIVED_TO_LOCK =
            "location_type = 'MOVING' AND is_lock_on_arrival AND move_arrive_at <= :now";

    /**
     * 지금 위도. {@code virtual_location l}과 그 대여소 {@code station_copy s}(LEFT JOIN), {@code :now}가 있는 조회에 넣는다. 이동 중이면 출발과 도착
     * 사이를 지난 시간만큼 나눠 계산하고, 대여소에 도착했으면 그 대여소의 지금 좌표다(R-SIM-03).
     */
    static final String LATITUDE_NOW = coordinateAt("latitude", "CAST(:now AS timestamptz)");

    /** 지금 경도. {@link #LATITUDE_NOW}와 같다. */
    static final String LONGITUDE_NOW = coordinateAt("longitude", "CAST(:now AS timestamptz)");

    /** 도착 시각이 지났는지. 도착은 다음 요청이나 상태 보고가 확정하므로 그 전에 읽는 조회에 넣는다(ERD 3.2). */
    private static final String IS_ARRIVED =
            "l.location_type = 'MOVING' AND l.move_arrive_at <= CAST(:now AS timestamptz)";

    /** 지금 위치 종류. {@code virtual_location l}과 {@code :now}가 있는 조회에 넣는다. */
    static final String LOCATION_TYPE_NOW =
            "CASE WHEN " + IS_ARRIVED + " THEN " + ARRIVED_TYPE + " ELSE l.location_type END";

    /** 지금 놓인 대여소. {@link #LOCATION_TYPE_NOW}와 같다. */
    static final String STATION_ID_NOW = "CASE WHEN " + IS_ARRIVED + " THEN l.move_to_station_id ELSE l.station_id END";

    private final JdbcClient jdbc;

    /** 바로 옮긴다. 차량과 정비센터의 좌표를 주지 않으면 지금 좌표를 옮겨 적는다. 창고에 있던 단말은 좌표가 없다. */
    public int place(
            List<String> deviceIds,
            LocationType type,
            @Nullable String stationId,
            @Nullable Double latitude,
            @Nullable Double longitude,
            OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE virtual_location t
                SET location_type = :type, station_id = :stationId,
                    latitude = CASE WHEN :type NOT IN ('WAREHOUSE', 'STATION')
                        THEN COALESCE(CAST(:latitude AS numeric), c.latitude) END,
                    longitude = CASE WHEN :type NOT IN ('WAREHOUSE', 'STATION')
                        THEN COALESCE(CAST(:longitude AS numeric), c.longitude) END,
                    stopped_at = CASE WHEN :type <> 'WAREHOUSE' THEN CAST(:now AS timestamptz) END,
                """ + CLEAR_MOVE_AND_BEACON + """
                FROM (SELECT l.device_id, %s AS latitude, %s AS longitude
                      FROM virtual_location l LEFT JOIN station_copy s ON s.station_id = l.station_id
                      WHERE l.device_id = ANY(:ids)) c
                WHERE t.device_id = c.device_id
                """.formatted(LATITUDE_NOW, LONGITUDE_NOW))
                .param("ids", deviceIds.toArray(String[]::new))
                .param("type", type.name())
                .param("stationId", stationId)
                .param("latitude", latitude)
                .param("longitude", longitude)
                .param("now", now)
                .update();
    }

    /**
     * 창고에 있는 단말을 정한 대여소에 놓는다(F-SIM-02 A1).
     *
     * @param stationByDevice 단말 번호별 대여소
     * @return 놓은 수. 창고를 떠난 단말은 바꾸지 않는다
     */
    public int placeFromWarehouse(Map<String, String> stationByDevice, OffsetDateTime now) {
        String[] deviceIds = stationByDevice.keySet().toArray(String[]::new);
        String[] stationIds = stationByDevice.values().toArray(String[]::new);
        return jdbc.sql("""
                UPDATE virtual_location l
                SET location_type = 'STATION', station_id = p.station_id, stopped_at = :now
                FROM unnest(CAST(:deviceIds AS text[]), CAST(:stationIds AS text[])) AS p(device_id, station_id)
                WHERE l.device_id = p.device_id AND l.location_type = 'WAREHOUSE'
                """)
                .param("deviceIds", deviceIds)
                .param("stationIds", stationIds)
                .param("now", now)
                .update();
    }

    /** 이동 중인 단말이 갈 대여소. 이동 중이 아니거나 대여소로 가지 않으면 null이다. 잠그지 않고 읽는다. */
    public @Nullable String findMovingTo(String deviceId) {
        return jdbc.sql("""
                SELECT move_to_station_id FROM virtual_location
                WHERE device_id = :deviceId AND location_type = 'MOVING' AND move_to_station_id IS NOT NULL
                """)
                .param("deviceId", deviceId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    public VirtualLocation get(String deviceId) {
        return jdbc.sql("""
                SELECT l.location_type, l.station_id, l.move_started_at, l.move_arrive_at, l.is_lock_on_arrival, l.stopped_at,
                       l.own_beacon_id, l.own_beacon_seen_at, l.other_beacon_tenant_id, l.other_beacon_id,
                       l.other_beacon_seen_at, d.tenant_id,
                       l.location_type IN ('STATION', 'MOVING') OR l.latitude IS NOT NULL AS has_point
                FROM virtual_location l JOIN virtual_device d ON d.device_id = l.device_id
                WHERE l.device_id = :deviceId
                """)
                .param("deviceId", deviceId)
                .query((rs, row) -> VirtualLocation.builder()
                        .locationType(LocationType.valueOf(rs.getString("location_type")))
                        .stationId(rs.getString("station_id"))
                        .hasPoint(rs.getBoolean("has_point"))
                        .moveStartedAt(rs.getObject("move_started_at", OffsetDateTime.class))
                        .moveArriveAt(rs.getObject("move_arrive_at", OffsetDateTime.class))
                        .isLockOnArrival(rs.getBoolean("is_lock_on_arrival"))
                        .stoppedAt(rs.getObject("stopped_at", OffsetDateTime.class))
                        .recentBeacons(new BeaconSighting(
                                seenBeacon(rs, rs.getString("tenant_id"), "own_beacon"),
                                seenBeacon(rs, rs.getString("other_beacon_tenant_id"), "other_beacon")))
                        .build())
                .single();
    }

    /**
     * 이동을 시작한다(F-SIM-03 2단계). 좌표를 모르는 곳에서 떠나면 출발 좌표를 도착 좌표와 같게 둔다.
     *
     * <p>창고처럼 좌표를 모르는 곳에서 좌표 없이 차량이나 정비센터로 떠나지 않는지는 부르는 쪽이 먼저 확인한다.
     */
    public void startMoving(
            String deviceId,
            Destination destination,
            OffsetDateTime now,
            OffsetDateTime arriveAt,
            boolean isLockOnArrival) {
        jdbc.sql("""
                UPDATE virtual_location t
                SET location_type = 'MOVING', station_id = NULL, latitude = NULL, longitude = NULL, stopped_at = NULL,
                    move_from_latitude = COALESCE(c.latitude, c.to_latitude),
                    move_from_longitude = COALESCE(c.longitude, c.to_longitude),
                    move_to_type = :type, move_to_station_id = :stationId,
                    move_to_latitude = c.to_latitude, move_to_longitude = c.to_longitude,
                    move_started_at = :now, move_arrive_at = :arriveAt, is_lock_on_arrival = :isLockOnArrival,
                """ + CLEAR_BEACON + """
                FROM (SELECT p.device_id, p.latitude, p.longitude,
                             COALESCE(d.latitude, CAST(:latitude AS numeric), p.latitude) AS to_latitude,
                             COALESCE(d.longitude, CAST(:longitude AS numeric), p.longitude) AS to_longitude
                      FROM (SELECT l.device_id, %s AS latitude, %s AS longitude
                            FROM virtual_location l LEFT JOIN station_copy s ON s.station_id = l.station_id
                            WHERE l.device_id = :deviceId) p
                      LEFT JOIN station_copy d ON d.station_id = :stationId) c
                WHERE t.device_id = c.device_id
                """.formatted(LATITUDE_NOW, LONGITUDE_NOW))
                .param("deviceId", deviceId)
                .param("type", destination.type().name())
                .param("stationId", destination.stationId())
                .param("latitude", destination.latitude())
                .param("longitude", destination.longitude())
                .param("now", now)
                .param("arriveAt", arriveAt)
                .param("isLockOnArrival", isLockOnArrival)
                .update();
    }

    /**
     * 도착 위치로 바꾸고 도착 시각부터 멈춘 것으로 한다.
     *
     * @param arriveAt 읽은 도착 시각
     * @return 이미 도착했거나 멈췄으면 0
     */
    public int arrive(String deviceId, OffsetDateTime arriveAt) {
        return jdbc.sql(("""
                UPDATE virtual_location
                SET location_type = %s,
                    station_id = move_to_station_id,
                    latitude = CASE WHEN move_to_type <> 'STATION' THEN move_to_latitude END,
                    longitude = CASE WHEN move_to_type <> 'STATION' THEN move_to_longitude END,
                    stopped_at = move_arrive_at,
                """ + CLEAR_MOVE + """
                WHERE device_id = :deviceId AND location_type = 'MOVING' AND move_arrive_at = :arriveAt
                """).formatted(ARRIVED_TYPE))
                .param("deviceId", deviceId)
                .param("arriveAt", arriveAt)
                .update();
    }

    /**
     * 지금 좌표에서 길 위로 멈추고 도착 뒤 잠금 예약을 지운다(F-SIM-03 A3).
     *
     * @param arriveAt 읽은 도착 시각
     * @return 이미 도착했거나 멈췄으면 0
     */
    public int stop(String deviceId, OffsetDateTime arriveAt, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE virtual_location t
                SET location_type = 'STREET', latitude = c.latitude, longitude = c.longitude, stopped_at = :now,
                """ + CLEAR_MOVE + """
                FROM (SELECT l.device_id, %s AS latitude, %s AS longitude
                      FROM virtual_location l LEFT JOIN station_copy s ON s.station_id = l.station_id
                      WHERE l.device_id = :deviceId) c
                WHERE t.device_id = c.device_id AND t.location_type = 'MOVING' AND t.move_arrive_at = :arriveAt
                """.formatted(LATITUDE_NOW, LONGITUDE_NOW))
                .param("deviceId", deviceId)
                .param("arriveAt", arriveAt)
                .param("now", now)
                .update();
    }

    /** 도착했고 이어서 잠가야 하는 단말(D-SIM-22). 도착한 순서다. */
    public List<String> findArrivedToLock(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT device_id FROM virtual_location
                WHERE
                """ + IS_ARRIVED_TO_LOCK + " ORDER BY move_arrive_at")
                .param("now", now)
                .query(String.class)
                .list();
    }

    /** {@link #findArrivedToLock} 가운데 그 비콘이 있는 대여소에 도착한 단말. 대여소에 있어야 비콘을 인식한다(S2). */
    public List<String> findArrivedToLockNear(String beaconId, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT device_id FROM virtual_location
                WHERE move_to_station_id = (SELECT station_id FROM virtual_beacon WHERE beacon_id = :beaconId) AND
                """ + IS_ARRIVED_TO_LOCK + " ORDER BY move_arrive_at")
                .param("beaconId", beaconId)
                .param("now", now)
                .query(String.class)
                .list();
    }

    /** 이번에 인식한 비콘만 바꾼다. 인식하지 못한 쪽은 움직일 때까지 마지막 기록이 남는다(Bike R-BIK-04). */
    public void saveSeen(String deviceId, BeaconSighting seen) {
        SeenBeacon own = seen.own();
        if (own != null) {
            jdbc.sql("""
                    UPDATE virtual_location SET own_beacon_id = :beaconId, own_beacon_seen_at = :seenAt
                    WHERE device_id = :deviceId
                    """)
                    .param("deviceId", deviceId)
                    .param("beaconId", own.beaconId())
                    .param("seenAt", own.seenAt())
                    .update();
        }
        SeenBeacon other = seen.other();
        if (other != null) {
            jdbc.sql("""
                    UPDATE virtual_location
                    SET other_beacon_tenant_id = :tenantId, other_beacon_id = :beaconId, other_beacon_seen_at = :seenAt
                    WHERE device_id = :deviceId
                    """)
                    .param("deviceId", deviceId)
                    .param("tenantId", other.tenantId())
                    .param("beaconId", other.beaconId())
                    .param("seenAt", other.seenAt())
                    .update();
        }
    }

    /**
     * 주어진 시각마다의 좌표를 시각 순서로 계산한다. 이동 중이면 시각마다 다르다.
     *
     * @return 좌표를 모르는 곳(창고)이면 빈 목록
     */
    public List<GpsPoint> measure(String deviceId, List<OffsetDateTime> times, BigDecimal horizontalErrorM) {
        return jdbc.sql("""
                SELECT p.measured_at, p.latitude, p.longitude
                FROM (SELECT m.measured_at, %s AS latitude, %s AS longitude
                      FROM virtual_location l
                      LEFT JOIN station_copy s ON s.station_id = l.station_id
                      CROSS JOIN unnest(CAST(:times AS timestamptz[])) AS m(measured_at)
                      WHERE l.device_id = :deviceId) p
                WHERE p.latitude IS NOT NULL
                ORDER BY p.measured_at
                """.formatted(
                                coordinateAt("latitude", "m.measured_at"), coordinateAt("longitude", "m.measured_at")))
                .param("deviceId", deviceId)
                .param("times", times.stream().map(OffsetDateTime::toString).toArray(String[]::new))
                .query((rs, row) -> new GpsPoint(
                        rs.getBigDecimal("latitude"),
                        rs.getBigDecimal("longitude"),
                        horizontalErrorM,
                        rs.getObject("measured_at", OffsetDateTime.class)))
                .list();
    }

    private static @Nullable SeenBeacon seenBeacon(ResultSet rs, @Nullable String tenantId, String prefix)
            throws SQLException {
        String beaconId = rs.getString(prefix + "_id");
        // 식별번호를 뗀 단말은 창고에 있어 비콘도 없다
        return beaconId == null || tenantId == null
                ? null
                : new SeenBeacon(tenantId, beaconId, rs.getObject(prefix + "_seen_at", OffsetDateTime.class));
    }

    private static String coordinateAt(String column, String time) {
        return """
                ROUND(CASE
                    WHEN l.location_type = 'STATION' THEN s.%1$s
                    WHEN l.location_type = 'MOVING' AND l.move_to_type = 'STATION' AND l.move_arrive_at <= %2$s
                        THEN (SELECT a.%1$s FROM station_copy a WHERE a.station_id = l.move_to_station_id)
                    WHEN l.location_type = 'MOVING' THEN l.move_from_%1$s + (l.move_to_%1$s - l.move_from_%1$s) * COALESCE(LEAST(1, GREATEST(0,
                        EXTRACT(EPOCH FROM %2$s - l.move_started_at)
                        / NULLIF(EXTRACT(EPOCH FROM l.move_arrive_at - l.move_started_at), 0))), 1)
                    ELSE l.%1$s END, 7)""".formatted(column, time);
    }
}
