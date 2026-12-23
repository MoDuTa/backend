package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.copy.BikeSnapshot;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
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

    private JdbcClient.StatementSpec bind(String sql, String bikeNo, BikeSnapshot.Reason reason) {
        return jdbc.sql(sql)
                .param("bikeNo", bikeNo)
                .param("reasonType", reason.reasonType())
                .param("basisId", reason.basisId())
                .param("appliedSeq", reason.appliedSeq());
    }
}
