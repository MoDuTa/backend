package com.moduta.payment.domain.refund;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;

@RequiredArgsConstructor
class RefundRepositoryCustomImpl implements RefundRepositoryCustom {

    private static final String IS_PROCESSING = """
            WHERE refund_id = :refundId AND tenant_id = :tenantId AND status = 'PROCESSING'
            """;

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(Refund refund) {
        return jdbc.sql("""
                INSERT INTO refund
                    (refund_id, refund_reason_id, payment_id, payment_item_id, tenant_id, user_id, amount,
                     card_cancel_amount, mileage_restore_amount, status, accepted_at, completed_at, next_check_at)
                VALUES (:refundId, :refundReasonId, :paymentId, :paymentItemId, :tenantId, :userId, :amount,
                        :cardCancelAmount, :mileageRestoreAmount, :status, :acceptedAt, :completedAt, :nextCheckAt)
                ON CONFLICT (refund_reason_id) DO NOTHING
                """)
                .param("refundId", refund.getRefundId())
                .param("refundReasonId", refund.getRefundReasonId())
                .param("paymentId", refund.getPaymentId())
                .param("paymentItemId", refund.getPaymentItemId())
                .param("tenantId", refund.getTenantId())
                .param("userId", refund.getUserId())
                .param("amount", refund.getAmount())
                .param("cardCancelAmount", refund.getCardCancelAmount())
                .param("mileageRestoreAmount", refund.getMileageRestoreAmount())
                .param("status", refund.getStatus().name())
                .param("acceptedAt", refund.getAcceptedAt())
                .param("completedAt", refund.getCompletedAt())
                .param("nextCheckAt", refund.getNextCheckAt())
                .update();
    }

    @Override
    public int markCancelRequested(Refund refund, OffsetDateTime requestedAt, OffsetDateTime nextCheckAt) {
        return update(refund, """
                UPDATE refund SET cancel_requested_at = :requestedAt, next_check_at = :nextCheckAt
                """ + IS_PROCESSING + """
                AND cancel_requested_at IS NOT DISTINCT FROM CAST(:readRequestedAt AS timestamptz)
                """)
                .param("requestedAt", requestedAt)
                .param("nextCheckAt", nextCheckAt)
                .param("readRequestedAt", refund.getCancelRequestedAt())
                .update();
    }

    @Override
    public int complete(Refund refund, OffsetDateTime completedAt) {
        return update(refund, """
                UPDATE refund SET status = 'COMPLETED', completed_at = :completedAt, next_check_at = NULL
                """ + IS_PROCESSING)
                .param("completedAt", completedAt)
                .update();
    }

    @Override
    public int fail(Refund refund, @Nullable DeclineReason declineReason, OffsetDateTime failedAt) {
        return update(refund, """
                UPDATE refund
                SET status = 'FAILED', fail_reason = 'CANCEL_DECLINED', decline_reason = :declineReason,
                    failed_at = :failedAt, next_check_at = NULL
                """ + IS_PROCESSING)
                .param("declineReason", declineReason == null ? null : declineReason.name())
                .param("failedAt", failedAt)
                .update();
    }

    @Override
    public int postpone(Refund refund, OffsetDateTime nextCheckAt) {
        return update(refund, """
                UPDATE refund SET check_count = check_count + 1, next_check_at = :nextCheckAt
                """ + IS_PROCESSING + "AND check_count = :readCheckCount")
                .param("nextCheckAt", nextCheckAt)
                .param("readCheckCount", refund.getCheckCount())
                .update();
    }

    @Override
    public int markAlerted(Refund refund, OffsetDateTime alertedAt) {
        return update(refund, """
                UPDATE refund SET ops_alerted_at = :alertedAt
                """ + IS_PROCESSING + "AND ops_alerted_at IS NULL")
                .param("alertedAt", alertedAt)
                .update();
    }

    private StatementSpec update(Refund refund, String sql) {
        return jdbc.sql(sql).param("refundId", refund.getRefundId()).param("tenantId", refund.getTenantId());
    }
}
