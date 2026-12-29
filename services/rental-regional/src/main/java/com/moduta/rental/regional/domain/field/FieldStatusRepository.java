package com.moduta.rental.regional.domain.field;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 노선 계산에 쓰는 한 지자체의 현재 상태(F-RNT-31). 같은 시점의 값이 되도록 한 트랜잭션에서 읽는다. */
@Repository
@RequiredArgsConstructor
public class FieldStatusRepository {

    private static final String PENDING = """
            EXISTS (SELECT 1 FROM usage_restriction r
                    WHERE r.bike_no = u.bike_no AND r.status = 'ACTIVE' AND r.applied_seq < r.set_seq%s)
            """;

    /** 대여소 밖 회수 대상의 조건. 여기에 드는 자전거는 대여소에 있는 회수 대상에서 뺀다. */
    private static final String OUTSIDE = """
            u.usage_status = 'UNRECOVERED' AND NOT u.is_signal_lost AND NOT u.is_long_unrecovered
              AND s.last_latitude IS NOT NULL AND s.last_longitude IS NOT NULL AND s.located_at IS NOT NULL
            """;

    private final JdbcClient jdbc;

    /** 대여소별 대여 가능 자전거 수. 재고 표가 아니라 자전거를 직접 센다. */
    public List<StationAvailability> findAvailabilities() {
        return jdbc.sql("""
                SELECT s.station_id, count(a.bike_no) AS available_count
                FROM station_copy s
                LEFT JOIN (SELECT u.bike_no, u.current_station_id
                           FROM bike_usage u JOIN bike_copy b ON b.bike_no = u.bike_no
                           WHERE u.usage_status = 'IDLE' AND b.operation_status = 'ACTIVE'
                             AND b.current_public_key IS NOT NULL AND NOT %s) a ON a.current_station_id = s.station_id
                GROUP BY s.station_id
                ORDER BY s.station_id
                """.formatted(PENDING.formatted("")))
                .query((rs, row) -> new StationAvailability(rs.getString("station_id"), rs.getInt("available_count")))
                .list();
    }

    /** 대여소에 있는 회수 대상. LTE 이상만 있는 자전거는 점검이 아니므로 뺀다. */
    public List<StationTarget> findStationTargets() {
        return jdbc.sql("""
                SELECT u.bike_no, u.current_station_id AS station_id, 'INSPECTION' AS reason
                FROM bike_usage u JOIN bike_copy b ON b.bike_no = u.bike_no
                WHERE u.usage_status = 'IDLE' AND (b.operation_status = 'INSPECTION' OR %s)
                UNION ALL
                SELECT u.bike_no, u.pre_lost_station_id, 'AUTO_LOST'
                FROM bike_usage u LEFT JOIN bike_last_seen s ON s.bike_no = u.bike_no
                WHERE u.usage_status = 'UNRECOVERED' AND u.lost_cause = 'AUTO' AND NOT u.is_long_unrecovered
                  AND u.pre_lost_station_id IS NOT NULL AND NOT (%s)
                ORDER BY bike_no
                """.formatted(PENDING.formatted(" AND r.reason_type <> 'LTE_FAULT'"), OUTSIDE))
                .query((rs, row) ->
                        new StationTarget(rs.getString("bike_no"), rs.getString("station_id"), rs.getString("reason")))
                .list();
    }

    /** 대여소 밖 회수 대상. 위치를 모르거나 신호가 끊긴 자전거는 뺀다. */
    public List<OutsideTarget> findOutsideTargets() {
        return jdbc.sql("""
                SELECT u.bike_no, u.unrecovered_reason, s.last_latitude, s.last_longitude, s.located_at
                FROM bike_usage u JOIN bike_last_seen s ON s.bike_no = u.bike_no
                WHERE %s
                ORDER BY u.bike_no
                """.formatted(OUTSIDE))
                .query((rs, row) -> new OutsideTarget(
                        rs.getString("bike_no"),
                        rs.getString("unrecovered_reason"),
                        rs.getDouble("last_latitude"),
                        rs.getDouble("last_longitude"),
                        rs.getObject("located_at", OffsetDateTime.class)))
                .list();
    }
}
