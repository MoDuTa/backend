package com.moduta.simulator.domain.device;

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

    /**
     * 지금 위도. {@code virtual_location l}과 그 대여소 {@code station_copy s}(LEFT JOIN), {@code :now}가 있는 조회에 넣는다. 이동 중이면 출발과 도착
     * 사이를 지난 시간만큼 나눠 계산한다(R-SIM-03).
     */
    static final String LATITUDE_NOW = coordinateNow("latitude");

    /** 지금 경도. {@link #LATITUDE_NOW}와 같다. */
    static final String LONGITUDE_NOW = coordinateNow("longitude");

    /** 이동 기록과 최근 인식 비콘을 비우는 갱신. 옮긴 뒤에 옛 대여소의 비콘이 남지 않게 한다. */
    static final String CLEAR_MOVE_AND_BEACON = """
                    move_from_latitude = NULL, move_from_longitude = NULL, move_to_type = NULL,
                    move_to_station_id = NULL, move_to_latitude = NULL, move_to_longitude = NULL,
                    move_started_at = NULL, move_arrive_at = NULL, is_lock_on_arrival = false,
                    own_beacon_id = NULL, own_beacon_seen_at = NULL, other_beacon_tenant_id = NULL,
                    other_beacon_id = NULL, other_beacon_seen_at = NULL
                    """;

    private final JdbcClient jdbc;

    /** 정비센터의 좌표를 주지 않으면 지금 좌표를 옮겨 적는다. 창고에 있던 단말은 좌표가 없다. */
    public int place(
            List<String> deviceIds,
            PlaceType type,
            @Nullable String stationId,
            @Nullable Double latitude,
            @Nullable Double longitude,
            OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE virtual_location t
                SET location_type = :type, station_id = :stationId,
                    latitude = CASE WHEN :type = 'CENTER' THEN COALESCE(CAST(:latitude AS numeric), c.latitude) END,
                    longitude = CASE WHEN :type = 'CENTER' THEN COALESCE(CAST(:longitude AS numeric), c.longitude) END,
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

    private static String coordinateNow(String column) {
        return """
                ROUND(CASE l.location_type
                    WHEN 'STATION' THEN s.%1$s
                    WHEN 'MOVING' THEN l.move_from_%1$s + (l.move_to_%1$s - l.move_from_%1$s) * COALESCE(LEAST(1, GREATEST(0,
                        EXTRACT(EPOCH FROM CAST(:now AS timestamptz) - l.move_started_at)
                        / NULLIF(EXTRACT(EPOCH FROM l.move_arrive_at - l.move_started_at), 0))), 1)
                    ELSE l.%1$s END, 7)""".formatted(column);
    }
}
