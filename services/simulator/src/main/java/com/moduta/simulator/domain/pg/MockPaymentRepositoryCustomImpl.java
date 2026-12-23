package com.moduta.simulator.domain.pg;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class MockPaymentRepositoryCustomImpl implements MockPaymentRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(MockPayment payment) {
        return jdbc.sql("""
                INSERT INTO mock_payment
                    (payment_id, amount, mock_card, result, is_responded, requested_at, visible_at)
                VALUES (:paymentId, :amount, :mockCard, :result, :isResponded, :requestedAt, :visibleAt)
                ON CONFLICT (payment_id) DO NOTHING
                """)
                .param("paymentId", payment.getPaymentId())
                .param("amount", payment.getAmount())
                .param("mockCard", payment.getMockCard().name())
                .param("result", payment.getResult().name())
                .param("isResponded", payment.isResponded())
                .param("requestedAt", payment.getRequestedAt())
                .param("visibleAt", payment.getVisibleAt())
                .update();
    }

    @Override
    public int addCanceledTotalIfCancelable(String paymentId, int cancelAmount, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE mock_payment SET canceled_total = canceled_total + :cancelAmount
                WHERE payment_id = :paymentId AND result = 'APPROVED'
                  AND (mock_card <> 'LATE_APPROVE' OR visible_at <= :now)
                  AND :cancelAmount <= amount - canceled_total
                """)
                .param("cancelAmount", cancelAmount)
                .param("paymentId", paymentId)
                .param("now", now)
                .update();
    }

    @Override
    public int deleteFinishedBefore(OffsetDateTime limit) {
        return jdbc.sql("""
                DELETE FROM mock_payment p
                WHERE p.requested_at < :limit AND (p.result = 'DECLINED' OR p.canceled_total = p.amount)
                  AND NOT EXISTS (SELECT 1 FROM mock_cancel c WHERE c.payment_id = p.payment_id)
                """).param("limit", limit).update();
    }
}
