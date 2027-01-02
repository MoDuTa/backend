package com.moduta.settlement.domain.refund;

import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 원 수납보다 먼저 와서 어떤 합계에도 넣지 않은 대기 환불(ERD 3.5) */
@Repository
@RequiredArgsConstructor
public class PendingRefundRepository {

    private static final RefundRowMapper ROW = new RefundRowMapper();

    private final JdbcClient jdbc;

    public Optional<Refund> find(String refundId) {
        return jdbc.sql("SELECT * FROM pending_refund WHERE refund_id = :refundId")
                .param("refundId", refundId)
                .query(ROW)
                .optional();
    }

    /** 이 항목들을 기다리는 환불. 여러 달의 월 정산을 늘 이른 달부터 잡게 정렬한다. */
    public List<Refund> findWaitingFor(Collection<String> paymentItemIds) {
        return jdbc.sql("""
                SELECT * FROM pending_refund WHERE payment_item_id = ANY(:paymentItemIds)
                ORDER BY settlement_month, refund_id
                """)
                .param("paymentItemIds", paymentItemIds.toArray(String[]::new))
                .query(ROW)
                .list();
    }

    /** 그 지자체·정산월의 대기 환불이 기다리는 항목 가운데 수납을 이미 반영한 것 */
    public List<String> findReflectedOrigins(String tenantId, LocalDate month) {
        return jdbc.sql("""
                SELECT DISTINCT p.payment_item_id
                FROM pending_refund p JOIN collection_item c USING (payment_item_id)
                WHERE p.tenant_id = :tenantId AND p.settlement_month = :month
                ORDER BY p.payment_item_id
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .query(String.class)
                .list();
    }

    /** 그 지자체·정산월에 남은 대기 환불의 건수와 합계. 수납은 0이다. */
    public MonthlyTotals sum(String tenantId, LocalDate month) {
        return jdbc.sql("""
                SELECT count(*) AS refund_count, COALESCE(sum(amount), 0) AS amount,
                       COALESCE(sum(card_cancel_amount), 0) AS card, COALESCE(sum(mileage_restore_amount), 0) AS mileage
                FROM pending_refund WHERE tenant_id = :tenantId AND settlement_month = :month
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .query((rs, row) -> new MonthlyTotals(
                        0,
                        0,
                        0,
                        0,
                        rs.getLong("refund_count"),
                        rs.getLong("amount"),
                        rs.getLong("card"),
                        rs.getLong("mileage")))
                .single();
    }

    /** 월 정산의 대기 건수를 먼저 올린 트랜잭션에서 넣는다. */
    public void insert(Refund refund) {
        jdbc.sql("""
                INSERT INTO pending_refund
                    (refund_id, payment_item_id, payment_id, tenant_id, item_type, completed_at, settlement_month,
                     amount, card_cancel_amount, mileage_restore_amount, source)
                VALUES (:refundId, :paymentItemId, :paymentId, :tenantId, :itemType, :completedAt, :month,
                        :total, :card, :mileage, :source)
                """)
                .param("refundId", refund.refundId())
                .param("paymentItemId", refund.paymentItemId())
                .param("paymentId", refund.paymentId())
                .param("tenantId", refund.tenantId())
                .param("itemType", refund.itemType().name())
                .param("completedAt", refund.completedAt())
                .param("month", refund.settlementMonth())
                .param("total", refund.amount().total())
                .param("card", refund.amount().card())
                .param("mileage", refund.amount().mileage())
                .param("source", refund.source().name())
                .update();
    }

    /** 이미 꺼냈으면 0 */
    public int delete(String refundId) {
        return jdbc.sql("DELETE FROM pending_refund WHERE refund_id = :refundId")
                .param("refundId", refundId)
                .update();
    }
}
