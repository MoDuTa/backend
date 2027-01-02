package com.moduta.billing.domain.charge;

import com.moduta.billing.domain.CheckPlan;
import java.sql.Types;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class DiffRefundRepositoryCustomImpl implements DiffRefundRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(DiffRefund refund) {
        jdbc.sql("""
                INSERT INTO diff_refund
                    (refund_reason_id, rental_id, revision, attempt_seq, tenant_id, payment_id, payment_item_id, amount,
                     status, next_check_at, restarted_by)
                VALUES (:refundReasonId, :rentalId, :revision, :attemptSeq, :tenantId, :paymentId, :paymentItemId,
                        :amount, :status, :nextCheckAt, :restartedBy)
                """)
                .param("refundReasonId", refund.getRefundReasonId())
                .param("rentalId", refund.getRentalId())
                .param("revision", refund.getRevision())
                .param("attemptSeq", refund.getAttemptSeq())
                .param("tenantId", refund.getTenantId())
                .param("paymentId", refund.getPaymentId())
                .param("paymentItemId", refund.getPaymentItemId())
                .param("amount", refund.getAmount())
                .param("status", refund.getStatus().name())
                .param("nextCheckAt", refund.getNextCheckAt())
                .param("restartedBy", refund.getRestartedBy(), Types.VARCHAR)
                .update();
    }

    @Override
    public int requestIfUnchanged(DiffRefund refund, OffsetDateTime requestedAt, CheckPlan plan) {
        return jdbc.sql("""
                UPDATE diff_refund
                SET status = 'REQUESTED', requested_at = COALESCE(requested_at, :requestedAt),
                    check_count = :checkCount, next_check_at = :nextCheckAt
                WHERE refund_reason_id = :refundReasonId AND status IN ('WAITING', 'REQUESTED')
                  AND next_check_at = :readNextCheckAt
                """)
                .param("refundReasonId", refund.getRefundReasonId())
                .param("requestedAt", requestedAt)
                .param("checkCount", plan.checkCount())
                .param("nextCheckAt", plan.nextCheckAt())
                .param("readNextCheckAt", refund.getNextCheckAt())
                .update();
    }

    @Override
    public int completeIfNotCompleted(String refundReasonId, Completion completion) {
        return jdbc.sql("""
                UPDATE diff_refund
                SET status = 'COMPLETED', payment_refund_id = :paymentRefundId, card_cancel_amount = :cardCancelAmount,
                    mileage_restore_amount = :mileageRestoreAmount, closed_at = :completedAt, next_check_at = NULL
                WHERE refund_reason_id = :refundReasonId AND status IN ('WAITING', 'REQUESTED', 'FAILED')
                """)
                .param("refundReasonId", refundReasonId)
                .param("paymentRefundId", completion.paymentRefundId())
                .param("cardCancelAmount", completion.cardCancelAmount())
                .param("mileageRestoreAmount", completion.mileageRestoreAmount())
                .param("completedAt", completion.completedAt())
                .update();
    }

    @Override
    public int failIfOpen(String refundReasonId, Failure failure) {
        return jdbc.sql("""
                UPDATE diff_refund
                SET status = 'FAILED', payment_refund_id = :paymentRefundId, fail_reason = :failReason,
                    decline_reason = :declineReason, closed_at = :closedAt, next_check_at = NULL
                WHERE refund_reason_id = :refundReasonId AND status IN ('WAITING', 'REQUESTED')
                """)
                .param("refundReasonId", refundReasonId)
                .param("paymentRefundId", failure.paymentRefundId(), Types.VARCHAR)
                .param("failReason", failure.failReason())
                .param("declineReason", failure.declineReason(), Types.VARCHAR)
                .param("closedAt", failure.closedAt())
                .update();
    }

    @Override
    public int markOpsAlertedIfUnchanged(String refundReasonId, CheckPlan plan, OffsetDateTime alertedAt) {
        return jdbc.sql("""
                UPDATE diff_refund SET ops_alerted_at = :alertedAt
                WHERE refund_reason_id = :refundReasonId AND status IN ('WAITING', 'REQUESTED')
                  AND check_count = :checkCount AND ops_alerted_at IS NULL
                """)
                .param("refundReasonId", refundReasonId)
                .param("checkCount", plan.checkCount())
                .param("alertedAt", alertedAt)
                .update();
    }

    @Override
    public int markOperatorAlertedIfOpen(String refundReasonId, OffsetDateTime alertedAt) {
        return jdbc.sql("""
                UPDATE diff_refund SET operator_alerted_at = :alertedAt
                WHERE refund_reason_id = :refundReasonId AND status IN ('WAITING', 'REQUESTED')
                  AND operator_alerted_at IS NULL
                """)
                .param("refundReasonId", refundReasonId)
                .param("alertedAt", alertedAt)
                .update();
    }
}
