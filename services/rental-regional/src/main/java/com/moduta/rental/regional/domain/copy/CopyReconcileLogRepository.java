package com.moduta.rental.regional.domain.copy;

import java.time.Duration;
import java.time.OffsetDateTime;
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
     * @return 0이면 이미 끝났거나 다른 pod가 하고 있다
     */
    public int claimIfOpen(ReconcileSlot slot, OffsetDateTime now, Duration retryAfter) {
        return bind("""
                INSERT INTO copy_reconcile_log (target_type, reconcile_date, slot_no, started_at)
                VALUES (:targetType, :reconcileDate, :slotNo, :now)
                ON CONFLICT (target_type, reconcile_date, slot_no) DO UPDATE SET started_at = EXCLUDED.started_at
                WHERE copy_reconcile_log.finished_at IS NULL AND copy_reconcile_log.started_at <= :retryBefore
                """, slot, now).param("retryBefore", now.minus(retryAfter)).update();
    }

    /** 0이면 다시 맡은 다른 pod가 먼저 끝냈다. */
    public int finishIfOpen(ReconcileSlot slot, int changedCount, OffsetDateTime now) {
        return bind("""
                UPDATE copy_reconcile_log SET finished_at = :now, changed_count = :changedCount
                WHERE target_type = :targetType AND reconcile_date = :reconcileDate AND slot_no = :slotNo
                  AND finished_at IS NULL
                """, slot, now).param("changedCount", changedCount).update();
    }

    private JdbcClient.StatementSpec bind(String sql, ReconcileSlot slot, OffsetDateTime now) {
        return jdbc.sql(sql)
                .param("targetType", slot.target().name())
                .param("reconcileDate", slot.reconcileDate())
                .param("slotNo", slot.slotNo())
                .param("now", now);
    }
}
