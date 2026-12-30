package com.moduta.rental.regional.domain.bike;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 자전거의 이용 상태, 마지막 위치, 변경 이력 조회(ERD 3.11~3.14). */
@Repository
@RequiredArgsConstructor
public class BikeQueryRepository {

    private final JdbcClient jdbc;

    /** 자전거 번호 순으로 읽는다. */
    public List<BikeRecord> find(BikeFilter filter, @Nullable String afterBikeNo, int limit) {
        @Nullable UsageStatus usageStatus = filter.usageStatus();
        return jdbc.sql("""
                SELECT u.bike_no, u.usage_status, u.unrecovered_reason, u.current_station_id,
                       CAST(s.last_latitude AS float8) AS last_latitude,
                       CAST(s.last_longitude AS float8) AS last_longitude, s.located_at, u.is_signal_lost,
                       s.lte_received_at, u.is_long_unrecovered,
                       EXISTS (SELECT 1 FROM usage_restriction r
                               WHERE r.bike_no = u.bike_no AND r.status = 'ACTIVE'
                                 AND r.applied_seq < r.set_seq) AS has_pending_restriction
                FROM bike_usage u LEFT JOIN bike_last_seen s ON s.bike_no = u.bike_no
                WHERE (CAST(:bikeNo AS varchar) IS NULL OR u.bike_no = :bikeNo)
                  AND (CAST(:stationId AS varchar) IS NULL OR u.current_station_id = :stationId)
                  AND (CAST(:usageStatus AS varchar) IS NULL OR u.usage_status = :usageStatus)
                  AND (CAST(:isSignalLost AS boolean) IS NULL OR u.is_signal_lost = :isSignalLost)
                  AND (CAST(:afterBikeNo AS varchar) IS NULL OR u.bike_no > :afterBikeNo)
                ORDER BY u.bike_no
                LIMIT :limit
                """)
                .param("bikeNo", filter.bikeNo())
                .param("stationId", filter.stationId())
                .param("usageStatus", usageStatus == null ? null : usageStatus.name())
                .param("isSignalLost", filter.isSignalLost())
                .param("afterBikeNo", afterBikeNo)
                .param("limit", limit)
                .query((rs, row) -> BikeRecord.builder()
                        .bikeNo(rs.getString("bike_no"))
                        .usageStatus(UsageStatus.valueOf(rs.getString("usage_status")))
                        .unrecoveredReason(reason(rs, "unrecovered_reason"))
                        .currentStationId(rs.getString("current_station_id"))
                        .lastLatitude(rs.getObject("last_latitude", Double.class))
                        .lastLongitude(rs.getObject("last_longitude", Double.class))
                        .locatedAt(rs.getObject("located_at", OffsetDateTime.class))
                        .signalLost(rs.getBoolean("is_signal_lost"))
                        .lteReceivedAt(rs.getObject("lte_received_at", OffsetDateTime.class))
                        .longUnrecovered(rs.getBoolean("is_long_unrecovered"))
                        .pendingRestriction(rs.getBoolean("has_pending_restriction"))
                        .build())
                .list();
    }

    /** 이 지자체의 자전거인지 */
    public boolean exists(String bikeNo) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM bike_usage WHERE bike_no = :bikeNo)")
                .param("bikeNo", bikeNo)
                .query(Boolean.class)
                .single();
    }

    /** 최근 변경부터 읽는다. */
    public List<UsageHistory> findHistories(String bikeNo, @Nullable UsageHistoryKey after, int limit) {
        return jdbc.sql("""
                SELECT * FROM bike_usage_history
                WHERE bike_no = :bikeNo
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (changed_at, history_id) < (:afterAt, :afterId))
                ORDER BY changed_at DESC, history_id DESC
                LIMIT :limit
                """)
                .param("bikeNo", bikeNo)
                .param("afterAt", after == null ? null : after.changedAt())
                .param("afterId", after == null ? 0L : after.historyId())
                .param("limit", limit)
                .query((rs, row) -> toHistory(rs))
                .list();
    }

    /** 미회수 자전거를 최근에 미회수가 된 것부터 읽는다. */
    public List<UnrecoveredBike> findUnrecovered(UnrecoveredFilter filter, @Nullable UnrecoveredKey after, int limit) {
        @Nullable UnrecoveredReason reason = filter.reason();
        return jdbc.sql("""
                SELECT u.bike_no, u.unrecovered_reason, h.changed_at AS unrecovered_at, h.cause_type, h.cause_id,
                       u.lost_cause, u.pre_lost_station_id, CAST(s.last_latitude AS float8) AS last_latitude,
                       CAST(s.last_longitude AS float8) AS last_longitude, s.located_at, u.is_signal_lost,
                       u.is_long_unrecovered, u.recovery_failed_at
                FROM bike_usage u
                JOIN LATERAL (SELECT changed_at, cause_type, cause_id FROM bike_usage_history
                              WHERE bike_no = u.bike_no AND to_status = 'UNRECOVERED'
                              ORDER BY changed_at DESC, history_id DESC
                              LIMIT 1) h ON true
                LEFT JOIN bike_last_seen s ON s.bike_no = u.bike_no
                WHERE u.usage_status = 'UNRECOVERED'
                  AND (CAST(:reason AS varchar) IS NULL OR u.unrecovered_reason = :reason)
                  AND (CAST(:isLongUnrecovered AS boolean) IS NULL OR u.is_long_unrecovered = :isLongUnrecovered)
                  AND h.changed_at >= :startsAt AND h.changed_at < :endsBefore
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (h.changed_at, u.bike_no) < (:afterAt, :afterBikeNo))
                ORDER BY h.changed_at DESC, u.bike_no DESC
                LIMIT :limit
                """)
                .param("reason", reason == null ? null : reason.name())
                .param("isLongUnrecovered", filter.isLongUnrecovered())
                .param("startsAt", filter.startsAt())
                .param("endsBefore", filter.endsBefore())
                .param("afterAt", after == null ? null : after.unrecoveredAt())
                .param("afterBikeNo", after == null ? null : after.bikeNo())
                .param("limit", limit)
                .query((rs, row) -> toUnrecovered(rs))
                .list();
    }

    private static UsageHistory toHistory(ResultSet rs) throws SQLException {
        String fromStatus = rs.getString("from_status");
        return UsageHistory.builder()
                .historyId(rs.getLong("history_id"))
                .changedAt(rs.getObject("changed_at", OffsetDateTime.class))
                .fromStatus(fromStatus == null ? null : UsageStatus.valueOf(fromStatus))
                .toStatus(UsageStatus.valueOf(rs.getString("to_status")))
                .toReason(reason(rs, "to_reason"))
                .fromStationId(rs.getString("from_station_id"))
                .toStationId(rs.getString("to_station_id"))
                .causeType(rs.getString("cause_type"))
                .causeId(rs.getString("cause_id"))
                .actorId(rs.getString("actor_id"))
                .build();
    }

    private static UnrecoveredBike toUnrecovered(ResultSet rs) throws SQLException {
        return UnrecoveredBike.builder()
                .bikeNo(rs.getString("bike_no"))
                .unrecoveredReason(UnrecoveredReason.valueOf(rs.getString("unrecovered_reason")))
                .unrecoveredAt(rs.getObject("unrecovered_at", OffsetDateTime.class))
                .causeType(rs.getString("cause_type"))
                .causeId(rs.getString("cause_id"))
                .lostCause(rs.getString("lost_cause"))
                .preLostStationId(rs.getString("pre_lost_station_id"))
                .lastLatitude(rs.getObject("last_latitude", Double.class))
                .lastLongitude(rs.getObject("last_longitude", Double.class))
                .locatedAt(rs.getObject("located_at", OffsetDateTime.class))
                .signalLost(rs.getBoolean("is_signal_lost"))
                .longUnrecovered(rs.getBoolean("is_long_unrecovered"))
                .recoveryFailedAt(rs.getObject("recovery_failed_at", OffsetDateTime.class))
                .build();
    }

    private static @Nullable UnrecoveredReason reason(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : UnrecoveredReason.valueOf(value);
    }
}
