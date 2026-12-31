package com.moduta.settlement.domain.refund;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 합계에 반영한 환불(ERD 3.4). 환불마다 한 행이다(기본 키). */
@Repository
@RequiredArgsConstructor
public class RefundItemRepository {

    private static final RefundRowMapper ROW = new RefundRowMapper();

    private final JdbcClient jdbc;

    public Optional<Refund> find(String refundId) {
        return jdbc.sql("SELECT * FROM refund_item WHERE refund_id = :refundId")
                .param("refundId", refundId)
                .query(ROW)
                .optional();
    }

    /**
     * 월 정산을 먼저 바꾼 트랜잭션에서 넣는다.
     *
     * @param wasPending 원 수납을 기다렸던 환불인지
     */
    public void insert(Refund refund, boolean wasPending) {
        jdbc.sql("""
                INSERT INTO refund_item
                    (refund_id, payment_item_id, payment_id, tenant_id, item_type, completed_at, settlement_month,
                     amount, card_cancel_amount, mileage_restore_amount, source, was_pending)
                VALUES (:refundId, :paymentItemId, :paymentId, :tenantId, :itemType, :completedAt, :month,
                        :total, :card, :mileage, :source, :wasPending)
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
                .param("wasPending", wasPending)
                .update();
    }
}
