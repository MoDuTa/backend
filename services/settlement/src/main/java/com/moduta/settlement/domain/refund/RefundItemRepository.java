package com.moduta.settlement.domain.refund;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 합계에 반영한 환불(ERD 3.4). 환불마다 한 행이다(기본 키). */
@Repository
@RequiredArgsConstructor
public class RefundItemRepository {

    private static final RefundRowMapper ROW = new RefundRowMapper();

    /** 반영한 환불과 대기 환불을 한 번에 읽는다. 따로 읽으면 그사이 대기에서 꺼낸 환불을 놓친다. */
    private static final String WITH_PENDING = """
            SELECT * FROM (
                SELECT refund_id, payment_item_id, payment_id, tenant_id, item_type, completed_at, amount,
                       card_cancel_amount, mileage_restore_amount, source
                FROM refund_item
                UNION ALL
                SELECT refund_id, payment_item_id, payment_id, tenant_id, item_type, completed_at, amount,
                       card_cancel_amount, mileage_restore_amount, source
                FROM pending_refund
            ) r
            """;

    private final JdbcClient jdbc;

    public Optional<Refund> find(String refundId) {
        return jdbc.sql("SELECT * FROM refund_item WHERE refund_id = :refundId")
                .param("refundId", refundId)
                .query(ROW)
                .optional();
    }

    /** 이 번호들 가운데 반영했거나 대기 중인 환불. 정산월과 관계없이 찾는다. */
    public List<Refund> findAllWithPending(Collection<String> refundIds) {
        return jdbc.sql(WITH_PENDING + "WHERE refund_id = ANY(:refundIds)")
                .param("refundIds", refundIds.toArray(String[]::new))
                .query(ROW)
                .list();
    }

    /** 그 지자체·정산월에 반영했거나 대기 중인 환불의 번호. 번호 순서다. */
    public List<String> findIdsWithPending(String tenantId, LocalDate month) {
        return jdbc.sql("""
                SELECT refund_id FROM refund_item WHERE tenant_id = :tenantId AND settlement_month = :month
                UNION ALL
                SELECT refund_id FROM pending_refund WHERE tenant_id = :tenantId AND settlement_month = :month
                ORDER BY refund_id
                """)
                .param("tenantId", tenantId)
                .param("month", month)
                .query(String.class)
                .list();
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
