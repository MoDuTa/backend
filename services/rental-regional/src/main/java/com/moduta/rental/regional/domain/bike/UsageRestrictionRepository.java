package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** rental이 bike에 요청한 사용 제한(ERD 3.14). */
@Repository
@RequiredArgsConstructor
public class UsageRestrictionRepository {

    /** LTE 이상 지정 r이 지자체 통신 장애와 겹치지 않는다. 끊기기 시작한 때부터 풀릴 때까지를 본다(D-RNT-242). */
    private static final String IS_OUTSIDE_OUTAGE = """
            NOT EXISTS (SELECT 1 FROM comm_outage o
                        WHERE o.started_at < COALESCE(r.cleared_at, :now)
                          AND COALESCE(o.ended_at, :now) > r.requested_at - make_interval(secs => :silentSeconds))
            """;

    /** p를 푼 뒤에 같은 사유·근거로 다시 지정하지 않았다. bike는 더 큰 순번만 반영하므로 앞의 해제는 보낼 필요가 없다. */
    private static final String IS_LATEST = """
            NOT EXISTS (SELECT 1 FROM usage_restriction n
                        WHERE n.bike_no = p.bike_no AND n.reason_type = p.reason_type
                          AND n.basis_id IS NOT DISTINCT FROM p.basis_id AND n.set_seq > p.set_seq)
            """;

    private final JdbcClient jdbc;

    /** bike가 아직 반영하지 않은 지정이 있는지. 있으면 자전거의 운영 상태와 상관없이 빌려주지 않는다. */
    public boolean hasPending(String bikeNo) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM usage_restriction
                               WHERE bike_no = :bikeNo AND status = 'ACTIVE' AND applied_seq < set_seq)
                """).param("bikeNo", bikeNo).query(Boolean.class).single();
    }

    /** bike가 아직 반영하지 않은 지정 가운데 점검을 거는 것이 있는지. LTE 이상은 대여만 막으므로 뺀다(F-RNT-24 E8). */
    public boolean hasPendingInspection(String bikeNo) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM usage_restriction
                               WHERE bike_no = :bikeNo AND status = 'ACTIVE' AND applied_seq < set_seq
                                 AND reason_type <> 'LTE_FAULT')
                """).param("bikeNo", bikeNo).query(Boolean.class).single();
    }

    /**
     * 새 순번으로 점검을 지정한다. 같은 사유·근거로 이미 걸려 있으면 그 지정의 순번을 올린다(R-RNT-14).
     *
     * <p>순번을 올리지 않으면 정비 중에 들어온 고장이 정비 완료로 함께 풀린다. 앞의 지정이 반영 전이면 늦은 발생 시각을 담고, 반영되지 않은 기간을 처음부터 센다.
     *
     * @param nextSendAt bike가 그때까지 반영하지 않으면 다시 보낼 시각
     */
    public UsageRestriction set(
            String bikeNo,
            String reasonType,
            @Nullable String basisId,
            OffsetDateTime occurredAt,
            OffsetDateTime now,
            OffsetDateTime nextSendAt) {
        return jdbc.sql("""
                WITH issued AS (
                    INSERT INTO restriction_seq (bike_no, reason_type, last_seq) VALUES (:bikeNo, :reasonType, 1)
                    ON CONFLICT (bike_no, reason_type) DO UPDATE SET last_seq = restriction_seq.last_seq + 1
                    RETURNING last_seq
                )
                INSERT INTO usage_restriction AS r
                    (bike_no, reason_type, basis_id, set_seq, occurred_at, requested_at, next_send_at)
                SELECT :bikeNo, :reasonType, CAST(:basisId AS varchar), last_seq, :occurredAt, :now, :nextSendAt
                FROM issued
                ON CONFLICT (bike_no, reason_type, (COALESCE(basis_id, ''))) WHERE status = 'ACTIVE' DO UPDATE
                SET set_seq = EXCLUDED.set_seq, next_send_at = EXCLUDED.next_send_at,
                    occurred_at = CASE WHEN r.applied_seq < r.set_seq
                                       THEN GREATEST(r.occurred_at, EXCLUDED.occurred_at)
                                       ELSE EXCLUDED.occurred_at END,
                    requested_at = CASE WHEN r.applied_seq < r.set_seq
                                        THEN r.requested_at ELSE EXCLUDED.requested_at END,
                    ops_alerted_at = CASE WHEN r.applied_seq < r.set_seq THEN r.ops_alerted_at END
                RETURNING r.set_seq, r.occurred_at
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .param("basisId", basisId)
                .param("occurredAt", occurredAt)
                .param("now", now)
                .param("nextSendAt", nextSendAt)
                .query((rs, row) -> new UsageRestriction(
                        bikeNo,
                        reasonType,
                        basisId,
                        rs.getLong("set_seq"),
                        rs.getObject("occurred_at", OffsetDateTime.class)))
                .single();
    }

    /** 센터 정비를 마친 자전거의 지정을 닫는다. LTE 이상은 통신이 회복돼야 풀리므로 남긴다(D-RNT-196). */
    public void closeByRepair(String bikeNo, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE usage_restriction SET status = 'CLEARED', cleared_at = :now, next_send_at = NULL
                WHERE bike_no = :bikeNo AND status = 'ACTIVE' AND reason_type <> 'LTE_FAULT'
                """).param("bikeNo", bikeNo).param("now", now).update();
    }

    /**
     * bike가 반영한 순번을 사유·근거별로 남긴다. 보낸 순번에 닿으면 다시 보내지 않는다.
     *
     * <p>반영한 지정을 bike가 이미 풀었으면 그 지정도 닫는다. 열어 두면 같은 사유의 다음 지정이 무시된다.
     */
    public void applyReason(String bikeNo, BikeSnapshot.Reason reason, OffsetDateTime now) {
        bind("""
                UPDATE usage_restriction
                SET applied_seq = :appliedSeq,
                    next_send_at = CASE WHEN :appliedSeq < COALESCE(clear_seq, set_seq) THEN next_send_at END
                WHERE bike_no = :bikeNo AND reason_type = :reasonType
                  AND basis_id IS NOT DISTINCT FROM CAST(:basisId AS varchar)
                  AND applied_seq < :appliedSeq
                """, bikeNo, reason).update();
        if (!reason.isActive()) {
            bind("""
                    UPDATE usage_restriction SET status = 'CLEARED', cleared_at = :now
                    WHERE bike_no = :bikeNo AND reason_type = :reasonType
                      AND basis_id IS NOT DISTINCT FROM CAST(:basisId AS varchar)
                      AND status = 'ACTIVE' AND set_seq <= :appliedSeq
                    """, bikeNo, reason).param("now", now).update();
        }
    }

    public boolean hasActiveLteFault(String bikeNo) {
        return hasActive(bikeNo, "LTE_FAULT");
    }

    /** 그 사유의 지정이 걸려 있는지. bike가 반영한 것도 센다. */
    public boolean hasActive(String bikeNo, String reasonType) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM usage_restriction
                               WHERE bike_no = :bikeNo AND reason_type = :reasonType AND status = 'ACTIVE')
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .query(Boolean.class)
                .single();
    }

    /** 그 사유의 지정이 마지막으로 풀린 시각. 풀린 적이 없으면 비어 있다. */
    public Optional<OffsetDateTime> findLastClearedAt(String bikeNo, String reasonType) {
        return jdbc.sql("""
                SELECT cleared_at FROM usage_restriction
                WHERE bike_no = :bikeNo AND reason_type = :reasonType AND cleared_at IS NOT NULL
                ORDER BY cleared_at DESC LIMIT 1
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .query(OffsetDateTime.class)
                .optional();
    }

    /**
     * 방금 지정한 LTE 이상이 LTE 반복 끊김인지(기능명세서 0.5, D-RNT-97).
     *
     * <p>통신 이상이 마지막으로 풀린 뒤의 지정만 세고, 지자체 통신 장애와 겹친 지정은 뺀다. 방금 한 지정이 빠지면 앞의 지정이 몇 번이든 반복 끊김이 아니다.
     *
     * @param setSeq 방금 지정한 순번
     * @param countedFrom 이때보다 뒤의 지정만 센다
     * @param silentFor LTE 이상을 지정할 때까지 끊겨 있던 시간
     */
    public boolean isLteRepeat(
            String bikeNo,
            long setSeq,
            int repeatCount,
            OffsetDateTime countedFrom,
            Duration silentFor,
            OffsetDateTime now) {
        return jdbc.sql("""
                SELECT count(*) >= :repeatCount AND COALESCE(bool_or(r.set_seq = :setSeq), false)
                FROM usage_restriction r
                WHERE r.bike_no = :bikeNo AND r.reason_type = 'LTE_FAULT' AND r.requested_at > :countedFrom
                  AND NOT EXISTS (SELECT 1 FROM usage_restriction c
                                  WHERE c.bike_no = r.bike_no AND c.reason_type = 'COMM_FAULT'
                                    AND c.cleared_at >= r.requested_at)
                  AND %s
                """.formatted(IS_OUTSIDE_OUTAGE))
                .param("bikeNo", bikeNo)
                .param("setSeq", setSeq)
                .param("repeatCount", repeatCount)
                .param("countedFrom", countedFrom)
                .param("silentSeconds", silentFor.toSeconds())
                .param("now", now)
                .query(Boolean.class)
                .single();
    }

    /** LTE 반복 끊김이 된 지정에 그때의 대여소를 남긴다(D-RNT-244). */
    public void markRepeatStation(String bikeNo, long setSeq, String stationId) {
        jdbc.sql("""
                UPDATE usage_restriction SET repeat_station_id = :stationId
                WHERE bike_no = :bikeNo AND reason_type = 'LTE_FAULT' AND set_seq = :setSeq
                """)
                .param("bikeNo", bikeNo)
                .param("setSeq", setSeq)
                .param("stationId", stationId)
                .update();
    }

    /**
     * {@code countedFrom} 뒤에 서로 다른 자전거 {@code bikeCount}대 이상이 LTE 반복 끊김이 된 대여소.
     *
     * <p>반복 끊김이 된 뒤에 그때가 지자체 통신 장애였던 것으로 판정될 수 있어, 장애와 겹친 지정을 여기서도 뺀다.
     *
     * @param silentFor LTE 이상을 지정할 때까지 끊겨 있던 시간
     */
    public List<LteShadow> findLteShadows(
            int bikeCount, OffsetDateTime countedFrom, Duration silentFor, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT r.repeat_station_id, string_agg(DISTINCT r.bike_no, ',' ORDER BY r.bike_no) AS bike_nos,
                       max(r.requested_at) AS last_repeated_at
                FROM usage_restriction r
                WHERE r.reason_type = 'LTE_FAULT' AND r.repeat_station_id IS NOT NULL
                  AND r.requested_at > :countedFrom
                  AND %s
                GROUP BY r.repeat_station_id
                HAVING count(DISTINCT r.bike_no) >= :bikeCount
                ORDER BY r.repeat_station_id
                """.formatted(IS_OUTSIDE_OUTAGE))
                .param("bikeCount", bikeCount)
                .param("countedFrom", countedFrom)
                .param("silentSeconds", silentFor.toSeconds())
                .param("now", now)
                .query((rs, row) -> new LteShadow(
                        rs.getString("repeat_station_id"),
                        List.of(rs.getString("bike_nos").split(",")),
                        rs.getObject("last_repeated_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * bike가 반영하지 않아 다시 보낼 때가 됐거나 운영 경보를 요청할 때가 된 것. 오래 기다린 것부터 준다.
     *
     * <p>풀린 뒤에 같은 사유로 다시 지정했으면 앞의 해제는 뺀다.
     *
     * @param alertBefore 요청한 때가 이때거나 더 앞이면 운영 경보를 요청한다
     */
    public List<PendingRestriction> findUnapplied(OffsetDateTime now, OffsetDateTime alertBefore, int limit) {
        return jdbc.sql("""
                SELECT p.* FROM (
                    SELECT restriction_id, bike_no, reason_type, basis_id, set_seq, next_send_at, applied_seq,
                           status = 'CLEARED' AS is_clear, COALESCE(clear_seq, set_seq) AS sent_seq,
                           COALESCE(cleared_at, occurred_at) AS sent_occurred_at,
                           COALESCE(cleared_at, requested_at) AS sent_at,
                           ops_alerted_at IS NULL AND COALESCE(cleared_at, requested_at) <= :alertBefore AS is_alert_due
                    FROM usage_restriction
                    WHERE next_send_at IS NOT NULL
                ) p
                WHERE p.applied_seq < p.sent_seq AND (p.next_send_at <= :now OR p.is_alert_due)
                  AND %s
                ORDER BY p.next_send_at, p.restriction_id
                LIMIT :limit
                """.formatted(IS_LATEST))
                .param("now", now)
                .param("alertBefore", alertBefore)
                .param("limit", limit)
                .query((rs, row) -> new PendingRestriction(
                        rs.getLong("restriction_id"),
                        rs.getString("bike_no"),
                        rs.getString("reason_type"),
                        rs.getString("basis_id"),
                        rs.getBoolean("is_clear"),
                        rs.getLong("sent_seq"),
                        rs.getObject("sent_occurred_at", OffsetDateTime.class),
                        rs.getObject("sent_at", OffsetDateTime.class),
                        rs.getObject("next_send_at", OffsetDateTime.class),
                        rs.getBoolean("is_alert_due")))
                .list();
    }

    /**
     * 다시 보낼 시각을 옮기고, 운영 경보를 요청할 것이면 그 시각을 남긴다.
     *
     * @return 0이면 다른 pod가 먼저 보냈거나, 그사이 bike가 반영했거나, 해제하거나 다시 지정했다
     */
    public int moveResendIfUnchanged(PendingRestriction due, OffsetDateTime next, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE usage_restriction p
                SET next_send_at = :next, ops_alerted_at = CASE WHEN :isAlertDue THEN :now ELSE p.ops_alerted_at END
                WHERE p.restriction_id = :restrictionId AND p.next_send_at = :nextSendAt
                  AND COALESCE(p.clear_seq, p.set_seq) = :setSeq AND p.applied_seq < :setSeq
                  AND %s
                """.formatted(IS_LATEST))
                .param("restrictionId", due.restrictionId())
                .param("nextSendAt", due.nextSendAt())
                .param("setSeq", due.setSeq())
                .param("isAlertDue", due.isAlertDue())
                .param("next", next)
                .param("now", now)
                .update();
    }

    /**
     * LTE 이상 지정을 풀고, 해제에 담을 새 지정 순번을 돌려준다(D-RNT-104).
     *
     * @param nextSendAt bike가 그때까지 반영하지 않으면 다시 보낼 시각
     * @return 풀 지정이 없으면 비어 있다
     */
    public Optional<Long> clearLteFaultIfActive(String bikeNo, OffsetDateTime now, OffsetDateTime nextSendAt) {
        return clearIfActive(bikeNo, "LTE_FAULT", null, now, nextSendAt);
    }

    /**
     * 그 번호로 미회수가 되면서 건 점검 지정을 풀고, 해제에 담을 새 지정 순번을 돌려준다(S4 4단계).
     *
     * @param basisId 지정할 때의 근거 번호. 도난 전환이면 대여 번호다(D-RNT-154)
     * @return 이미 풀렸으면 비어 있다
     */
    public Optional<Long> clearUnrecoveredIfActive(
            String bikeNo, String basisId, OffsetDateTime now, OffsetDateTime nextSendAt) {
        return clearIfActive(bikeNo, "UNRECOVERED", basisId, now, nextSendAt);
    }

    private Optional<Long> clearIfActive(
            String bikeNo, String reasonType, @Nullable String basisId, OffsetDateTime now, OffsetDateTime nextSendAt) {
        return jdbc.sql("""
                WITH target AS (
                    SELECT restriction_id, set_seq FROM usage_restriction
                    WHERE bike_no = :bikeNo AND reason_type = :reasonType AND status = 'ACTIVE'
                      AND basis_id IS NOT DISTINCT FROM CAST(:basisId AS varchar)
                    FOR UPDATE
                ), issued AS (
                    INSERT INTO restriction_seq (bike_no, reason_type, last_seq)
                    SELECT :bikeNo, :reasonType, set_seq + 1 FROM target
                    ON CONFLICT (bike_no, reason_type) DO UPDATE SET last_seq = restriction_seq.last_seq + 1
                    RETURNING last_seq
                )
                UPDATE usage_restriction r
                SET status = 'CLEARED', clear_seq = issued.last_seq, cleared_at = :now, next_send_at = :nextSendAt,
                    ops_alerted_at = NULL
                FROM target, issued
                WHERE r.restriction_id = target.restriction_id
                RETURNING r.clear_seq
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .param("basisId", basisId)
                .param("now", now)
                .param("nextSendAt", nextSendAt)
                .query(Long.class)
                .optional();
    }

    private JdbcClient.StatementSpec bind(String sql, String bikeNo, BikeSnapshot.Reason reason) {
        return jdbc.sql(sql)
                .param("bikeNo", bikeNo)
                .param("reasonType", reason.reasonType())
                .param("basisId", reason.basisId())
                .param("appliedSeq", reason.appliedSeq());
    }
}
