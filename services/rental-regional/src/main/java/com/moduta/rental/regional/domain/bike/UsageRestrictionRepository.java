package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** rental이 bike에 요청한 사용 제한(ERD 3.14). */
@Repository
@RequiredArgsConstructor
public class UsageRestrictionRepository {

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
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM usage_restriction
                               WHERE bike_no = :bikeNo AND reason_type = 'LTE_FAULT' AND status = 'ACTIVE')
                """).param("bikeNo", bikeNo).query(Boolean.class).single();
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
