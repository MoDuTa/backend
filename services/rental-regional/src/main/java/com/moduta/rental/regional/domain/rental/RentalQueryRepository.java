package com.moduta.rental.regional.domain.rental;

import com.moduta.rental.regional.domain.bike.UsageStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여의 조회. 자전거가 다른 대여로 넘어갔으면 이용 상태를 붙이지 않는다. */
@Repository
@RequiredArgsConstructor
public class RentalQueryRepository {

    private static final String SELECT = """
            SELECT r.rental_id, r.bike_no, left(r.user_id, 4) || '****' || right(r.user_id, 4) AS user_masked,
                   r.status, u.usage_status, r.started_at, r.due_at, r.ended_at, r.rent_station_id,
                   r.return_station_id, r.end_reason, r.fee_revision, f.amount AS fee_amount, r.is_theft_hold,
                   r.is_late_return, r.is_fee_pending, r.theft_converted_at
            FROM rental r
            LEFT JOIN bike_usage u ON u.bike_no = r.bike_no AND u.rental_id = r.rental_id AND r.status <> 'ENDED'
            LEFT JOIN rental_fee f ON f.rental_id = r.rental_id AND f.revision = r.fee_revision
            """;

    /** 이관 대여를 끝난 대여의 모양으로 읽는다. 컬럼의 순서는 {@link #SELECT}와 같다. */
    private static final String SELECT_MIGRATED = """
            SELECT m.history_id AS rental_id, m.bike_no,
                   left(m.user_id, 4) || '****' || right(m.user_id, 4) AS user_masked,
                   'ENDED' AS status, CAST(NULL AS varchar) AS usage_status, m.started_at,
                   CAST(NULL AS timestamptz) AS due_at, m.ended_at, m.rent_station_id,
                   m.return_station_id, m.end_reason, 0 AS fee_revision, m.legacy_fee AS fee_amount,
                   false AS is_theft_hold, CAST(NULL AS boolean) AS is_late_return, false AS is_fee_pending,
                   CAST(NULL AS timestamptz) AS theft_converted_at
            FROM migrated_rental m
            """;

    private final JdbcClient jdbc;

    /** 대여와 이관 대여를 함께 시작 시각의 역순으로 읽는다. */
    public List<RentalRecord> find(RentalFilter filter, @Nullable RentalKey after, int limit) {
        return jdbc.sql("(" + SELECT + """
                WHERE r.started_at >= coalesce(CAST(:startsAt AS timestamptz), '-infinity')
                  AND r.started_at < :endsBefore
                  AND (CAST(:stationId AS varchar) IS NULL
                       OR r.rent_station_id = :stationId OR r.return_station_id = :stationId)
                  AND (CAST(:endReason AS varchar) IS NULL OR r.end_reason = :endReason)
                  AND (CAST(:status AS varchar) IS NULL OR r.status = :status)
                  AND (CAST(:usageStatus AS varchar) IS NULL OR u.usage_status = :usageStatus)
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (r.started_at, r.rental_id) < (:afterAt, :afterId))
                ORDER BY r.started_at DESC, r.rental_id DESC
                LIMIT :limit)
                UNION ALL
                (""" + SELECT_MIGRATED + """
                WHERE (CAST(:status AS varchar) IS NULL OR :status = 'ENDED') AND CAST(:usageStatus AS varchar) IS NULL
                  AND m.started_at >= coalesce(CAST(:startsAt AS timestamptz), '-infinity')
                  AND m.started_at < :endsBefore
                  AND (CAST(:stationId AS varchar) IS NULL
                       OR m.rent_station_id = :stationId OR m.return_station_id = :stationId)
                  AND (CAST(:endReason AS varchar) IS NULL OR m.end_reason = :endReason)
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (m.started_at, m.history_id) < (:afterAt, :afterId))
                ORDER BY m.started_at DESC, m.history_id DESC
                LIMIT :limit)
                ORDER BY started_at DESC, rental_id DESC
                LIMIT :limit
                """)
                .param("startsAt", filter.startsAt())
                .param("endsBefore", filter.endsBefore())
                .param("stationId", filter.stationId())
                .param("endReason", nameOf(filter.endReason()))
                .param("status", nameOf(filter.status()))
                .param("usageStatus", nameOf(filter.usageStatus()))
                .param("afterAt", after == null ? null : after.startedAt())
                .param("afterId", after == null ? null : after.rentalId())
                .param("limit", limit)
                .query(RentalQueryRepository::toRental)
                .list();
    }

    public Optional<RentalRecord> find(String rentalId) {
        return jdbc.sql(SELECT + "WHERE r.rental_id = :rentalId")
                .param("rentalId", rentalId)
                .query(RentalQueryRepository::toRental)
                .optional();
    }

    public Optional<RentalRecord> findMigrated(String historyId) {
        return jdbc.sql(SELECT_MIGRATED + "WHERE m.history_id = :historyId")
                .param("historyId", historyId)
                .query(RentalQueryRepository::toRental)
                .optional();
    }

    /** 본인의 대여 */
    public Optional<RentalRecord> findMine(String rentalId, String userId) {
        return jdbc.sql(SELECT + "WHERE r.rental_id = :rentalId AND r.user_id = :userId")
                .param("rentalId", rentalId)
                .param("userId", userId)
                .query(RentalQueryRepository::toRental)
                .optional();
    }

    /** 본인의 끝난 대여 */
    public Optional<RentalRecord> findMineEnded(String rentalId, String userId) {
        return jdbc.sql(SELECT + "WHERE r.rental_id = :rentalId AND r.user_id = :userId AND r.status = 'ENDED'")
                .param("rentalId", rentalId)
                .param("userId", userId)
                .query(RentalQueryRepository::toRental)
                .optional();
    }

    /** 차수별 확정 요금. 차수 순서다. */
    public List<RentalFee> findFees(String rentalId) {
        return jdbc.sql("SELECT * FROM rental_fee WHERE rental_id = :rentalId ORDER BY revision")
                .param("rentalId", rentalId)
                .query((rs, row) -> new RentalFee(
                        rs.getInt("revision"),
                        rs.getInt("amount"),
                        EndReason.valueOf(rs.getString("end_reason")),
                        rs.getObject("ended_at", OffsetDateTime.class),
                        rs.getString("correction_cause"),
                        rs.getObject("confirmed_at", OffsetDateTime.class),
                        rs.getString("billing_result")))
                .list();
    }

    private static RentalRecord toRental(ResultSet rs, int row) throws SQLException {
        String usageStatus = rs.getString("usage_status");
        String endReason = rs.getString("end_reason");
        return RentalRecord.builder()
                .rentalId(rs.getString("rental_id"))
                .bikeNo(rs.getString("bike_no"))
                .userMasked(rs.getString("user_masked"))
                .status(RentalStatus.valueOf(rs.getString("status")))
                .usageStatus(usageStatus == null ? null : UsageStatus.valueOf(usageStatus))
                .startedAt(rs.getObject("started_at", OffsetDateTime.class))
                .dueAt(rs.getObject("due_at", OffsetDateTime.class))
                .endedAt(rs.getObject("ended_at", OffsetDateTime.class))
                .rentStationId(rs.getString("rent_station_id"))
                .returnStationId(rs.getString("return_station_id"))
                .endReason(endReason == null ? null : EndReason.valueOf(endReason))
                .feeRevision(rs.getInt("fee_revision"))
                .feeAmount(rs.getObject("fee_amount", Integer.class))
                .theftHold(rs.getBoolean("is_theft_hold"))
                .lateReturn(rs.getObject("is_late_return", Boolean.class))
                .feePending(rs.getBoolean("is_fee_pending"))
                .theftConvertedAt(rs.getObject("theft_converted_at", OffsetDateTime.class))
                .build();
    }

    private static @Nullable String nameOf(@Nullable Enum<?> value) {
        return value == null ? null : value.name();
    }
}
