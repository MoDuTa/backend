package com.moduta.rental.regional.application.watch;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.START;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.STATION;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.TENANT;

import com.moduta.rental.regional.domain.copy.StationSnapshot;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 단말 상태 감시 시험의 자전거 */
final class WatchSetup {

    private WatchSetup() {}

    /** 대여소에 오래전부터 있던 대기 자전거. 번호는 {@code 001-000100}부터 이어진다. */
    static void addFleet(JdbcClient jdbc, int from, int count, OffsetDateTime seenAt) {
        jdbc.sql("""
                INSERT INTO bike_copy (bike_no, bike_version, operation_status, current_public_key)
                SELECT '001-' || lpad(n::text, 6, '0'), 1, 'ACTIVE', decode(:key, 'base64')
                FROM generate_series(:first, :last) n
                """)
                .param("key", KEY)
                .param("first", from)
                .param("last", from + count - 1)
                .update();
        jdbc.sql("""
                INSERT INTO bike_usage (bike_no, usage_status, current_station_id, state_changed_at)
                SELECT '001-' || lpad(n::text, 6, '0'), 'IDLE', :stationId, :changedAt
                FROM generate_series(:first, :last) n
                """)
                .param("stationId", STATION)
                .param("changedAt", START.minusDays(30))
                .param("first", from)
                .param("last", from + count - 1)
                .update();
        jdbc.sql("""
                INSERT INTO bike_last_seen (bike_no, located_at, lte_received_at)
                SELECT '001-' || lpad(n::text, 6, '0'), :seenAt, :seenAt FROM generate_series(:first, :last) n
                """)
                .param("seenAt", seenAt)
                .param("first", from)
                .param("last", from + count - 1)
                .update();
    }

    static String bikeNo(int number) {
        return "001-%06d".formatted(number);
    }

    /** 마지막 위치 확인과 LTE 수신을 그 시각으로 둔다. */
    static void see(JdbcClient jdbc, String bikeNo, OffsetDateTime seenAt) {
        jdbc.sql("""
                INSERT INTO bike_last_seen (bike_no, located_at, lte_received_at) VALUES (:bikeNo, :seenAt, :seenAt)
                ON CONFLICT (bike_no) DO UPDATE SET located_at = :seenAt, lte_received_at = :seenAt
                """).param("bikeNo", bikeNo).param("seenAt", seenAt).update();
    }

    /** {@code condition}에 드는 자전거를 모두 그 시각에 본 것으로 둔다. */
    static void seeAll(JdbcClient jdbc, String condition, OffsetDateTime seenAt) {
        jdbc.sql("UPDATE bike_last_seen SET located_at = :seenAt, lte_received_at = :seenAt WHERE " + condition)
                .param("seenAt", seenAt)
                .update();
    }

    static Map<String, Object> usage(JdbcClient jdbc, String bikeNo) {
        return jdbc.sql("SELECT * FROM bike_usage WHERE bike_no = ?")
                .param(bikeNo)
                .query()
                .singleRow();
    }

    /** 그 사유를 새로 지정하면 순번이 겹쳐 실패하게 한다. */
    static void breakSeq(JdbcClient jdbc, String bikeNo, String reasonType) {
        jdbc.sql("""
                INSERT INTO usage_restriction
                    (bike_no, reason_type, status, set_seq, occurred_at, requested_at, cleared_at)
                VALUES (:bikeNo, :reasonType, 'CLEARED', 1, :at, :at, :at)
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .param("at", START.minusDays(30))
                .update();
    }

    /** 위도만 다른 대여소. 0.01도는 약 1.1km다. */
    static StationSnapshot stationAt(String stationId, long version, String status, double latitude) {
        return StationSnapshot.of(TENANT, stationId, version, latitude, 126.978, status, List.of());
    }

    /** 비콘 때문에 반납하지 못한 잠금. 단말은 모두 같고 순번만 다르다. 번호를 돌려준다. */
    static String addDenial(JdbcClient jdbc, String bikeNo, String reason, double latitude, OffsetDateTime judgedAt) {
        return addDenial(jdbc, bikeNo, reason, latitude, judgedAt, judgedAt);
    }

    static String addDenial(
            JdbcClient jdbc,
            String bikeNo,
            String reason,
            double latitude,
            OffsetDateTime lockedAt,
            OffsetDateTime judgedAt) {
        return jdbc.sql("""
                INSERT INTO lock_judgement
                    (device_key, event_seq, bike_no, rental_id, result, deny_reason, gps_usable_count,
                     center_latitude, center_longitude, locked_at, judged_at)
                SELECT decode(:key, 'base64'), count(*) + 1, :bikeNo, 'R', 'TEMP_LOCKED', :reason, 5,
                       :latitude, 126.978, :lockedAt, :judgedAt
                FROM lock_judgement
                RETURNING judgement_id::text
                """)
                .param("key", KEY)
                .param("bikeNo", bikeNo)
                .param("reason", reason)
                .param("latitude", latitude)
                .param("lockedAt", lockedAt)
                .param("judgedAt", judgedAt)
                .query(String.class)
                .single();
    }

    static void addOutage(JdbcClient jdbc, OffsetDateTime startedAt, OffsetDateTime endedAt) {
        jdbc.sql("INSERT INTO comm_outage (started_at, ended_at, lost_bike_count) VALUES (?, ?, 30)")
                .param(startedAt)
                .param(endedAt)
                .update();
    }
}
