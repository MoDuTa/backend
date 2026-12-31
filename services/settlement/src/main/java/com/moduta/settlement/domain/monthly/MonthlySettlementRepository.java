package com.moduta.settlement.domain.monthly;

import com.moduta.settlement.domain.SplitAmount;
import java.time.LocalDate;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 지자체·정산월 하나의 정산 상태와 합계(ERD 3.1). 확정은 비교할 때 읽은 {@code revision}으로 하므로 바꿀 때마다 1 올린다.
 *
 * <p>확정한 달은 바꾸지 않고 0을 돌려준다.
 */
@Repository
@RequiredArgsConstructor
public class MonthlySettlementRepository {

    private final JdbcClient jdbc;

    /** 그 달의 첫 수납이나 환불이면 집계 중으로 만든다. */
    public void createIfAbsent(String tenantId, LocalDate month) {
        jdbc.sql("""
                INSERT INTO monthly_settlement (tenant_id, settlement_month) VALUES (:tenantId, :month)
                ON CONFLICT (tenant_id, settlement_month) DO NOTHING
                """).param("tenantId", tenantId).param("month", month).update();
    }

    public int addCollectionIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, collect_count = collect_count + 1,
                    collect_amount = collect_amount + :total, collect_card_amount = collect_card_amount + :card,
                    collect_mileage_amount = collect_mileage_amount + :mileage
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }

    public int addRefundIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return addRefund(tenantId, month, amount, 0);
    }

    /** 기다리던 환불을 대기 건수에서 빼면서 합계에 더한다. */
    public int addWaitingRefundIfNotClosed(String tenantId, LocalDate month, SplitAmount amount) {
        return addRefund(tenantId, month, amount, 1);
    }

    /** 대기 환불은 건수만 세고 합계에 넣지 않는다(D-SET-14). */
    public int addPendingIfNotClosed(String tenantId, LocalDate month) {
        return changePending(tenantId, month, 1);
    }

    /** 반영할 수 없는 대기 환불을 건수에서 뺀다. */
    public int removePendingIfNotClosed(String tenantId, LocalDate month) {
        return changePending(tenantId, month, -1);
    }

    private int addRefund(String tenantId, LocalDate month, SplitAmount amount, int releasedPending) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, pending_refund_count = pending_refund_count - :releasedPending,
                    refund_count = refund_count + 1, refund_amount = refund_amount + :total,
                    refund_card_amount = refund_card_amount + :card,
                    refund_mileage_amount = refund_mileage_amount + :mileage
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("releasedPending", releasedPending)
                .param("total", amount.total())
                .param("card", amount.card())
                .param("mileage", amount.mileage())
                .update();
    }

    private int changePending(String tenantId, LocalDate month, int change) {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET revision = revision + 1, pending_refund_count = pending_refund_count + :change
                WHERE tenant_id = :tenantId AND settlement_month = :month AND status <> 'CLOSED'
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .param("change", change)
                .update();
    }
}
