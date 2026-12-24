package com.moduta.simulator.domain.pg;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class MockCancelRepositoryCustomImpl implements MockCancelRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(MockCancel cancel) {
        @Nullable CancelDeclineReason reason = cancel.getDeclineReason();
        return jdbc.sql("""
                INSERT INTO mock_cancel
                    (refund_id, payment_id, cancel_amount, result, decline_reason, is_responded, processed_at)
                VALUES (:refundId, :paymentId, :cancelAmount, :result, :declineReason, :isResponded, :processedAt)
                ON CONFLICT (refund_id) DO NOTHING
                """)
                .param("refundId", cancel.getRefundId())
                .param("paymentId", cancel.getPaymentId())
                .param("cancelAmount", cancel.getCancelAmount())
                .param("result", cancel.getResult().name())
                .param("declineReason", reason == null ? null : reason.name())
                .param("isResponded", cancel.isResponded())
                .param("processedAt", cancel.getProcessedAt())
                .update();
    }

    @Override
    public int deleteWithoutApprovalBefore(OffsetDateTime limit) {
        return jdbc.sql("""
                DELETE FROM mock_cancel c
                WHERE c.processed_at < :limit
                  AND NOT EXISTS (
                      SELECT 1 FROM mock_payment p WHERE p.payment_id = c.payment_id AND p.result = 'APPROVED')
                """).param("limit", limit).update();
    }
}
