package com.moduta.rental.regional.domain.copy;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 사본 대조 기록(ERD 3.32). */
@Repository
@RequiredArgsConstructor
public class CopyReconcileLogRepository {

    private final JdbcClient jdbc;

    /**
     * 그 자리의 대조를 맡는다. 끝내지 못한 대조는 시작한 지 {@code retryAfter}가 지나면 다시 맡을 수 있다.
     *
     * @return 이 자리의 대조를 처음 맡은 시각. 다시 맡아도 같다. 이미 끝났거나 다른 pod가 하고 있으면 비어 있다
     */
    public Optional<OffsetDateTime> claimIfOpen(ReconcileSlot slot, OffsetDateTime now, Duration retryAfter) {
        return bind("""
                INSERT INTO copy_reconcile_log (target_type, reconcile_date, slot_no, started_at, created_at)
                VALUES (:targetType, :reconcileDate, :slotNo, :now, :now)
                ON CONFLICT (target_type, reconcile_date, slot_no) DO UPDATE SET started_at = EXCLUDED.started_at
                WHERE copy_reconcile_log.finished_at IS NULL AND copy_reconcile_log.started_at <= :retryBefore
                RETURNING created_at
                """, slot, now)
                .param("retryBefore", now.minus(retryAfter))
                .query(OffsetDateTime.class)
                .optional();
    }

    /** 0이면 다시 맡은 다른 pod가 먼저 끝냈다. */
    public int finishIfOpen(ReconcileSlot slot, int changedCount, OffsetDateTime now) {
        return bind("""
                UPDATE copy_reconcile_log SET finished_at = :now, changed_count = :changedCount
                WHERE target_type = :targetType AND reconcile_date = :reconcileDate AND slot_no = :slotNo
                  AND finished_at IS NULL
                """, slot, now).param("changedCount", changedCount).update();
    }

    /**
     * 그 자리가 끝났으면 그날의 다음 자리를 연다. 정해진 때가 아닌 대조가 실패했을 때 같은 간격으로 다시 하고 경보하게 한다.
     *
     * <p>끝난 자리를 다시 열지 않는다. 마지막으로 성공한 시각이 사라져 {@link #findFailedSince}가 앞선 장애와 이어진 것으로 본다.
     */
    public int openNextIfFinished(ReconcileSlot slot, OffsetDateTime now) {
        return bind("""
                INSERT INTO copy_reconcile_log (target_type, reconcile_date, slot_no, started_at, created_at)
                SELECT target_type, reconcile_date, slot_no + 1, :now, :now FROM copy_reconcile_log
                WHERE target_type = :targetType AND reconcile_date = :reconcileDate AND slot_no = :slotNo
                  AND finished_at IS NOT NULL
                ON CONFLICT (target_type, reconcile_date, slot_no) DO NOTHING
                """, slot, now).update();
    }

    /** 그날 더 연 자리가 있으면 그 마지막 자리, 없으면 {@code slot} */
    public ReconcileSlot findLatest(ReconcileSlot slot) {
        int slotNo = jdbc.sql("""
                SELECT GREATEST(max(slot_no), :slotNo) FROM copy_reconcile_log
                WHERE target_type = :targetType AND reconcile_date = :reconcileDate
                """)
                .param("targetType", slot.target().name())
                .param("reconcileDate", slot.reconcileDate())
                .param("slotNo", slot.slotNo())
                .query(Integer.class)
                .single();
        return new ReconcileSlot(slot.target(), slot.reconcileDate(), slotNo);
    }

    /** 그 대상의 대조를 한 번이라도 끝냈는지 */
    public boolean hasFinished(CopyTarget target) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM copy_reconcile_log
                               WHERE target_type = :targetType AND finished_at IS NOT NULL)
                """)
                .param("targetType", target.name())
                .query(Boolean.class)
                .single();
    }

    /** 마지막으로 끝낸 대조 뒤에 끝내지 못한 첫 대조를 처음 맡은 시각. 날이 바뀌어 새 대조를 맡아도 같다. */
    public Optional<OffsetDateTime> findFailedSince(CopyTarget target) {
        return jdbc.sql("""
                SELECT created_at FROM copy_reconcile_log
                WHERE target_type = :targetType AND finished_at IS NULL
                  AND created_at > COALESCE((SELECT max(finished_at) FROM copy_reconcile_log
                                             WHERE target_type = :targetType), '-infinity')
                ORDER BY created_at LIMIT 1
                """)
                .param("targetType", target.name())
                .query(OffsetDateTime.class)
                .optional();
    }

    private JdbcClient.StatementSpec bind(String sql, ReconcileSlot slot, OffsetDateTime now) {
        return jdbc.sql(sql)
                .param("targetType", slot.target().name())
                .param("reconcileDate", slot.reconcileDate())
                .param("slotNo", slot.slotNo())
                .param("now", now);
    }
}
