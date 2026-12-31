package com.moduta.rental.central.domain.handover;

import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 인수 검증에서 나눠 받은 원본의 번호와 최종 차수(ERD 3.44). 마지막 묶음까지 모아 대조한 뒤 지운다. */
@Repository
@RequiredArgsConstructor
public class HandoverDigestRepository {

    /** 돌려주는 누락·불일치 번호의 최대 수(안) */
    static final int MAX_IDS = 1000;

    private final JdbcClient jdbc;

    /** 묶음을 넣는다. 다시 온 묶음은 한 번만 남는다. */
    public void insertIfAbsent(HandoverRound round, OffsetDateTime baseAt, List<SourceRide> rides) {
        jdbc.sql("""
                INSERT INTO handover_digest
                    (prev_tenant_id, end_applied_no, verify_round, base_at, ride_id, fee_revision)
                SELECT :tenantId, :endAppliedNo, :verifyRound, :baseAt, ride_id, fee_revision
                FROM unnest(CAST(:rideIds AS varchar[]), CAST(:feeRevisions AS integer[])) AS r(ride_id, fee_revision)
                ORDER BY ride_id
                ON CONFLICT DO NOTHING
                """)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .param("baseAt", baseAt)
                .param("rideIds", rides.stream().map(SourceRide::rideId).toArray(String[]::new))
                .param(
                        "feeRevisions",
                        rides.stream().map(SourceRide::feeRevision).toArray(Integer[]::new))
                .update();
    }

    /** 그 시각에 읽은 원본으로 모은 수. 원본을 다시 읽어 보낸 묶음은 세지 않는다. */
    public int count(HandoverRound round, OffsetDateTime baseAt) {
        return jdbc.sql("""
                SELECT count(*) FROM handover_digest
                WHERE prev_tenant_id = :tenantId AND end_applied_no = :endAppliedNo AND verify_round = :verifyRound
                  AND base_at = :baseAt
                """)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .param("baseAt", baseAt)
                .query(Integer.class)
                .single();
    }

    /**
     * 모은 원본과 중앙 이용 내역을 대조한다. 누락과 불일치의 기준은 ERD 3.43이다.
     *
     * <p>그 지자체의 행을 모두 읽는다. 다른 지자체의 행은 읽지 않게 번호 범위를 함께 적는다.
     */
    public HandoverComparison compare(HandoverRound round, OffsetDateTime baseAt) {
        return jdbc.sql("""
                WITH source AS (
                    SELECT ride_id, fee_revision FROM handover_digest
                    WHERE prev_tenant_id = :tenantId AND end_applied_no = :endAppliedNo AND verify_round = :verifyRound
                      AND base_at = :baseAt
                ), ride AS (
                    SELECT h.ride_id, coalesce(h.fee_revision, 0) AS fee_revision, h.is_detail_preserved,
                           (h.user_id IS NULL AND h.unlinked_at IS NULL) OR w.user_id IS NOT NULL AS is_link_wrong
                    FROM ride_history h
                    LEFT JOIN (SELECT DISTINCT user_id FROM withdrawal_lock WHERE status = 'CONFIRMED') w
                        ON w.user_id = h.user_id
                    WHERE h.tenant_id = :tenantId
                      AND h.ride_id BETWEEN :tenantId || '-00000000-0000-0000-0000-000000000000'
                                        AND :tenantId || '-ffffffff-ffff-ffff-ffff-ffffffffffff'
                ), compared AS (
                    SELECT coalesce(s.ride_id, r.ride_id) AS ride_id, r.ride_id IS NOT NULL AS is_received,
                           s.ride_id IS NOT NULL AND (r.ride_id IS NULL OR NOT r.is_detail_preserved) AS is_missing,
                           r.ride_id IS NOT NULL
                               AND (s.ride_id IS NULL OR s.fee_revision <> r.fee_revision OR r.is_link_wrong)
                               AS is_mismatched
                    FROM source s
                    FULL JOIN ride r ON r.ride_id = s.ride_id
                )
                SELECT count(*) FILTER (WHERE is_received) AS received_count,
                       count(*) FILTER (WHERE is_missing) AS missing_count,
                       count(*) FILTER (WHERE is_mismatched) AS mismatch_count,
                       (array_agg(ride_id ORDER BY ride_id) FILTER (WHERE is_missing))[1\\:%1$d] AS missing_ids,
                       (array_agg(ride_id ORDER BY ride_id) FILTER (WHERE is_mismatched))[1\\:%1$d] AS mismatch_ids
                FROM compared
                """.formatted(MAX_IDS))
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .param("baseAt", baseAt)
                .query((rs, row) -> new HandoverComparison(
                        rs.getInt("received_count"),
                        rs.getInt("missing_count"),
                        rs.getInt("mismatch_count"),
                        ids(rs, "missing_ids"),
                        ids(rs, "mismatch_ids")))
                .single();
    }

    /** 확정한 차수의 묶음을 원본을 읽은 시각과 상관없이 모두 지운다. */
    public void delete(HandoverRound round) {
        jdbc.sql("""
                DELETE FROM handover_digest
                WHERE prev_tenant_id = :tenantId AND end_applied_no = :endAppliedNo AND verify_round = :verifyRound
                """)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .update();
    }

    /** 이 시각보다 먼저 받은 것을 {@code limit}건까지 지운다. */
    public int deleteReceivedBefore(OffsetDateTime receivedBefore, int limit) {
        return jdbc.sql("""
                DELETE FROM handover_digest
                WHERE created_at < :receivedBefore
                  AND ctid IN (SELECT ctid FROM handover_digest WHERE created_at < :receivedBefore LIMIT :limit)
                """)
                .param("receivedBefore", receivedBefore)
                .param("limit", limit)
                .update();
    }

    private static List<String> ids(ResultSet rs, String column) throws SQLException {
        @Nullable Array array = rs.getArray(column);
        return array == null ? List.of() : List.of((String[]) array.getArray());
    }
}
