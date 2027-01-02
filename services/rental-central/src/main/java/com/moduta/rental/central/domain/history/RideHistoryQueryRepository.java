package com.moduta.rental.central.domain.history;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 중앙 이용 내역의 조회(ERD 3.40~3.42).
 *
 * <p>조회 전환 여부와 1년이 지난 대여의 상세는 여기서 거르지 않는다. 인수 검증은 두 기준 없이 같은 조회를 쓴다(D-RNT-201).
 */
@Repository
@RequiredArgsConstructor
public class RideHistoryQueryRepository {

    private static final String SELECT = """
            SELECT r.*, left(r.user_id, 4) || '****' || right(r.user_id, 4) AS user_masked,
                   EXISTS (SELECT 1 FROM handover_verification v
                           WHERE v.prev_tenant_id = r.tenant_id AND v.switched_at IS NOT NULL) AS is_switched
            FROM ride_history r
            """;

    private final JdbcClient jdbc;

    /** 본인의 끝난 대여를 종료 시각의 역순으로 읽는다. 1년이 지난 대여는 요금이 1원 이상이고 5년이 지나지 않은 것만 읽는다. */
    public List<RideHistory> findMine(
            String userId, DatePeriod period, RideVisibility visibility, @Nullable RideKey after, int limit) {
        return jdbc.sql(SELECT + """
                WHERE r.user_id = :userId AND r.is_end_received
                  AND r.ended_at >= :startsAt AND r.ended_at < :endsBefore
                  AND (r.ended_at >= :detailFrom OR (r.fee_amount >= 1 AND r.ended_at > :feeOnlyAfter))
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (r.ended_at, r.ride_id) < (:afterAt, :afterId))
                ORDER BY r.ended_at DESC, r.ride_id DESC
                LIMIT :limit
                """)
                .param("userId", userId)
                .param("startsAt", period.startsAt())
                .param("endsBefore", period.endsBefore())
                .param("detailFrom", visibility.detailFrom())
                .param("feeOnlyAfter", visibility.feeOnlyAfter())
                .param("afterAt", after == null ? null : after.at())
                .param("afterId", after == null ? null : after.rideId())
                .param("limit", limit)
                .query(RideHistoryQueryRepository::toRide)
                .list();
    }

    /** 지역에서 상세를 넘겨받은 본인의 대여 */
    public Optional<RideHistory> findMinePreserved(String tenantId, String rideId, String userId) {
        return jdbc.sql(SELECT + """
                WHERE r.ride_id = :rideId AND r.tenant_id = :tenantId AND r.user_id = :userId
                  AND r.is_detail_preserved AND r.is_end_received
                """)
                .param("rideId", rideId)
                .param("tenantId", tenantId)
                .param("userId", userId)
                .query(RideHistoryQueryRepository::toRide)
                .optional();
    }

    /** 지역에서 상세를 넘겨받은 그 지자체의 대여를 시작 시각의 역순으로 읽는다. */
    public List<RideHistory> findPreserved(
            String tenantId, PreservedRideFilter filter, @Nullable RideKey after, int limit) {
        return jdbc.sql(SELECT + """
                WHERE r.tenant_id = :tenantId AND r.is_detail_preserved AND r.is_end_received
                  AND r.started_at >= :startsAt AND r.started_at < :endsBefore
                  AND (CAST(:stationId AS varchar) IS NULL
                       OR r.rent_station_id = :stationId OR r.return_station_id = :stationId)
                  AND (CAST(:endReason AS varchar) IS NULL OR r.end_reason = :endReason)
                  AND (CAST(:afterAt AS timestamptz) IS NULL OR (r.started_at, r.ride_id) < (:afterAt, :afterId))
                ORDER BY r.started_at DESC, r.ride_id DESC
                LIMIT :limit
                """)
                .param("tenantId", tenantId)
                .param("startsAt", filter.period().startsAt())
                .param("endsBefore", filter.period().endsBefore())
                .param("stationId", filter.stationId())
                .param(
                        "endReason",
                        filter.endReason() == null ? null : filter.endReason().name())
                .param("afterAt", after == null ? null : after.at())
                .param("afterId", after == null ? null : after.rideId())
                .param("limit", limit)
                .query(RideHistoryQueryRepository::toRide)
                .list();
    }

    public Optional<RideHistory> findPreserved(String tenantId, String rideId) {
        return jdbc.sql(SELECT + """
                WHERE r.ride_id = :rideId AND r.tenant_id = :tenantId AND r.is_detail_preserved AND r.is_end_received
                """)
                .param("rideId", rideId)
                .param("tenantId", tenantId)
                .query(RideHistoryQueryRepository::toRide)
                .optional();
    }

    /** 그 지자체에 회원과 연결된 대여가 남아 있는지. 상세를 넘겨받지 않은 대여도 센다. */
    public boolean hasLinked(String tenantId) {
        // 하나도 없으면 그 지자체의 행을 모두 읽는다. 다른 지자체의 행은 읽지 않게 번호 범위를 함께 적는다(ERD 3.43)
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM ride_history
                    WHERE tenant_id = :tenantId AND user_id IS NOT NULL
                      AND ride_id BETWEEN :tenantId || '-00000000-0000-0000-0000-000000000000'
                                      AND :tenantId || '-ffffffff-ffff-ffff-ffff-ffffffffffff')
                """).param("tenantId", tenantId).query(Boolean.class).single();
    }

    /** 시민 본인이 상세를 볼 수 있는 대여가 그 지자체에 있는지. 조건은 {@link #findMinePreserved}와 1년 기준을 합친 것이다. */
    public boolean hasViewable(String tenantId, RideVisibility visibility) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM ride_history
                    WHERE tenant_id = :tenantId AND user_id IS NOT NULL
                      AND is_detail_preserved AND is_end_received AND ended_at >= :detailFrom)
                """)
                .param("tenantId", tenantId)
                .param("detailFrom", visibility.detailFrom())
                .query(Boolean.class)
                .single();
    }

    /**
     * 인수 검증에서 조회해 볼 대여를 최근에 시작한 순서로 고른다. 상세를 넘겨받지 않은 대여도 고른다(D-RNT-201).
     *
     * @param isLinkedOnly 회원과 연결된 대여만 고를지
     */
    public List<RideCheckTarget> findCheckTargets(String tenantId, boolean isLinkedOnly, int limit) {
        // hasLinked처럼 번호 범위를 함께 적는다
        return jdbc.sql("""
                SELECT ride_id, user_id, started_at FROM ride_history
                WHERE tenant_id = :tenantId AND (NOT :isLinkedOnly OR user_id IS NOT NULL)
                  AND ride_id BETWEEN :tenantId || '-00000000-0000-0000-0000-000000000000'
                                  AND :tenantId || '-ffffffff-ffff-ffff-ffff-ffffffffffff'
                ORDER BY started_at DESC NULLS LAST, ride_id DESC
                LIMIT :limit
                """)
                .param("tenantId", tenantId)
                .param("isLinkedOnly", isLinkedOnly)
                .param("limit", limit)
                .query((rs, row) -> new RideCheckTarget(
                        rs.getString("ride_id"),
                        rs.getString("user_id"),
                        rs.getObject("started_at", OffsetDateTime.class)))
                .list();
    }

    /** 보존한 차수별 요금. 차수 순서다. */
    public List<RideFeeRevision> findFees(String rideId) {
        return jdbc.sql("SELECT * FROM ride_fee_history WHERE ride_id = :rideId ORDER BY revision")
                .param("rideId", rideId)
                .query((rs, row) -> new RideFeeRevision(
                        rs.getInt("revision"),
                        rs.getInt("amount"),
                        EndReason.valueOf(rs.getString("end_reason")),
                        rs.getObject("ended_at", OffsetDateTime.class),
                        rs.getString("correction_cause"),
                        rs.getObject("confirmed_at", OffsetDateTime.class),
                        rs.getString("billing_result")))
                .list();
    }

    /** 보존한 신고와 처리 결과. 신고한 순서다. */
    public List<RideReport> findReports(String rideId) {
        return jdbc.sql("SELECT * FROM ride_report_history WHERE ride_id = :rideId ORDER BY reported_at, report_id")
                .param("rideId", rideId)
                .query((rs, row) -> new RideReport(
                        rs.getString("report_id"),
                        rs.getString("report_type"),
                        rs.getObject("reported_at", OffsetDateTime.class),
                        rs.getString("status"),
                        rs.getString("resolution"),
                        rs.getObject("resolved_at", OffsetDateTime.class)))
                .list();
    }

    private static RideHistory toRide(ResultSet rs, int row) throws SQLException {
        return RideHistory.builder()
                .rideId(rs.getString("ride_id"))
                .tenantId(rs.getString("tenant_id"))
                .userMasked(rs.getString("user_masked"))
                .bikeNo(rs.getString("bike_no"))
                .startedAt(rs.getObject("started_at", OffsetDateTime.class))
                .dueAt(rs.getObject("due_at", OffsetDateTime.class))
                .endedAt(rs.getObject("ended_at", OffsetDateTime.class))
                .rentStationId(rs.getString("rent_station_id"))
                .returnStationId(rs.getString("return_station_id"))
                .rentStationName(rs.getString("rent_station_name"))
                .returnStationName(rs.getString("return_station_name"))
                .endReason(EndReason.valueOf(rs.getString("end_reason")))
                .lateReturn(rs.getObject("is_late_return", Boolean.class))
                .feeRevision(rs.getInt("fee_revision"))
                .feeAmount(rs.getObject("fee_amount", Integer.class))
                .legacyFeeUnit(rs.getString("legacy_fee_unit"))
                .switched(rs.getBoolean("is_switched"))
                .build();
    }
}
