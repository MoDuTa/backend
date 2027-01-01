package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PassRefundRepositoryCustomImpl implements PassRefundRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(PassRefund refund) {
        jdbc.sql("""
                INSERT INTO pass_refund
                    (refund_attempt_id, pass_id, user_id, tenant_id, request_key, payment_id, payment_item_id, amount,
                     refund_rule, status, requested_at, next_check_at)
                VALUES (:refundAttemptId, :passId, :userId, :tenantId, :requestKey, :paymentId, :paymentItemId,
                        :amount, :refundRule, :status, :requestedAt, :nextCheckAt)
                """)
                .param("refundAttemptId", refund.getRefundAttemptId())
                .param("passId", refund.getPassId())
                .param("userId", refund.getUserId())
                .param("tenantId", refund.getTenantId())
                .param("requestKey", refund.getRequestKey())
                .param("paymentId", refund.getPaymentId())
                .param("paymentItemId", refund.getPaymentItemId())
                .param("amount", refund.getAmount())
                .param("refundRule", refund.getRefundRule().name())
                .param("status", refund.getStatus().name())
                .param("requestedAt", refund.getRequestedAt())
                .param("nextCheckAt", refund.getNextCheckAt())
                .update();
    }

    @Override
    public int markProcessingGuidedIfChecking(String refundAttemptId) {
        return jdbc.sql("""
                UPDATE pass_refund SET is_processing_guided = true
                WHERE refund_attempt_id = :refundAttemptId AND status = 'CHECKING'
                """).param("refundAttemptId", refundAttemptId).update();
    }

    @Override
    public int startCheckIfUnchanged(PassRefund refund, CheckPlan plan) {
        return jdbc.sql("""
                UPDATE pass_refund
                SET check_count = :checkCount, next_check_at = :nextCheckAt, is_processing_guided = true
                WHERE refund_attempt_id = :refundAttemptId AND status = 'CHECKING' AND next_check_at = :readNextCheckAt
                """)
                .param("refundAttemptId", refund.getRefundAttemptId())
                .param("checkCount", plan.checkCount())
                .param("nextCheckAt", plan.nextCheckAt())
                .param("readNextCheckAt", refund.getNextCheckAt())
                .update();
    }

    @Override
    public int completeIfChecking(String refundAttemptId, Completion completion) {
        return jdbc.sql("""
                UPDATE pass_refund
                SET status = 'COMPLETED', payment_refund_id = :paymentRefundId, card_cancel_amount = :cardCancelAmount,
                    mileage_restore_amount = :mileageRestoreAmount, closed_at = :completedAt, next_check_at = NULL
                WHERE refund_attempt_id = :refundAttemptId AND status = 'CHECKING'
                """)
                .param("refundAttemptId", refundAttemptId)
                .param("paymentRefundId", completion.paymentRefundId())
                .param("cardCancelAmount", completion.cardCancelAmount())
                .param("mileageRestoreAmount", completion.mileageRestoreAmount())
                .param("completedAt", completion.completedAt())
                .update();
    }

    @Override
    public Optional<Boolean> rejectIfChecking(String refundAttemptId, Rejection rejection) {
        return jdbc.sql("""
                UPDATE pass_refund
                SET status = 'REJECTED', payment_refund_id = :paymentRefundId, fail_reason = :failReason,
                    closed_at = :closedAt, next_check_at = NULL
                WHERE refund_attempt_id = :refundAttemptId AND status = 'CHECKING'
                RETURNING is_processing_guided
                """)
                .param("refundAttemptId", refundAttemptId)
                .param("paymentRefundId", rejection.paymentRefundId(), Types.VARCHAR)
                .param("failReason", rejection.failReason())
                .param("closedAt", rejection.closedAt())
                .query(Boolean.class)
                .optional();
    }

    @Override
    public int markOpsAlertedIfUnchanged(String refundAttemptId, CheckPlan plan, OffsetDateTime alertedAt) {
        return jdbc.sql("""
                UPDATE pass_refund SET ops_alerted_at = :alertedAt
                WHERE refund_attempt_id = :refundAttemptId AND status = 'CHECKING' AND check_count = :checkCount
                  AND ops_alerted_at IS NULL
                """)
                .param("refundAttemptId", refundAttemptId)
                .param("checkCount", plan.checkCount())
                .param("alertedAt", alertedAt)
                .update();
    }
}
