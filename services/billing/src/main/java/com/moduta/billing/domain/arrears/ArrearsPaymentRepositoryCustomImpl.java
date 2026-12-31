package com.moduta.billing.domain.arrears;

import com.moduta.billing.domain.CheckPlan;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class ArrearsPaymentRepositoryCustomImpl implements ArrearsPaymentRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(ArrearsPayment payment, List<Arrears> targets) {
        jdbc.sql("""
                INSERT INTO arrears_payment
                    (request_id, user_id, tenant_id, request_key, total_amount, status, requested_at, next_check_at)
                VALUES (:requestId, :userId, :tenantId, :requestKey, :totalAmount, :status, :requestedAt, :nextCheckAt)
                """)
                .param("requestId", payment.getRequestId())
                .param("userId", payment.getUserId())
                .param("tenantId", payment.getTenantId())
                .param("requestKey", payment.getRequestKey())
                .param("totalAmount", payment.getTotalAmount())
                .param("status", payment.getStatus().name())
                .param("requestedAt", payment.getRequestedAt())
                .param("nextCheckAt", payment.getNextCheckAt())
                .update();
        for (int index = 0; index < targets.size(); index++) {
            Arrears target = targets.get(index);
            jdbc.sql("""
                    INSERT INTO arrears_payment_item (request_id, arrears_id, item_seq, amount)
                    VALUES (:requestId, :arrearsId, :itemSeq, :amount)
                    """)
                    .param("requestId", payment.getRequestId())
                    .param("arrearsId", target.getArrearsId())
                    .param("itemSeq", index + 1)
                    .param("amount", target.getAmount())
                    .update();
        }
    }

    @Override
    public void linkRequestKey(String requestId, String userId, String requestKey) {
        jdbc.sql("INSERT INTO arrears_payment_key (user_id, request_key, request_id) VALUES (?, ?, ?)")
                .param(userId)
                .param(requestKey)
                .param(requestId)
                .update();
    }

    @Override
    public int savePaymentIdIfAwaiting(String requestId, String paymentId, OffsetDateTime nextCheckAt) {
        return jdbc.sql("""
                UPDATE arrears_payment SET payment_id = :paymentId, check_count = 0,
                    next_check_at = GREATEST(next_check_at, :nextCheckAt)
                WHERE request_id = :requestId AND status = 'CHECKING' AND payment_id IS NULL
                """)
                .param("requestId", requestId)
                .param("paymentId", paymentId)
                .param("nextCheckAt", nextCheckAt)
                .update();
    }

    @Override
    public int markDelayGuidedIfAwaiting(String requestId) {
        return jdbc.sql("""
                UPDATE arrears_payment SET is_delay_guided = true
                WHERE request_id = :requestId AND status = 'CHECKING' AND payment_id IS NULL
                """).param("requestId", requestId).update();
    }

    @Override
    public int startCheckIfUnchanged(ArrearsPayment payment, CheckPlan plan) {
        return jdbc.sql("""
                UPDATE arrears_payment SET check_count = :checkCount, next_check_at = :nextCheckAt
                WHERE request_id = :requestId AND status = 'CHECKING' AND next_check_at = :readNextCheckAt
                  AND check_count = :readCheckCount AND payment_id IS NOT DISTINCT FROM :readPaymentId
                """)
                .param("requestId", payment.getRequestId())
                .param("checkCount", plan.checkCount())
                .param("nextCheckAt", plan.nextCheckAt())
                .param("readNextCheckAt", payment.getNextCheckAt())
                .param("readCheckCount", payment.getCheckCount())
                .param("readPaymentId", payment.getPaymentId())
                .update();
    }

    @Override
    public int markOpsAlertedIfUnchanged(String requestId, CheckPlan plan, OffsetDateTime alertedAt) {
        return jdbc.sql("""
                UPDATE arrears_payment SET ops_alerted_at = :alertedAt
                WHERE request_id = :requestId AND status = 'CHECKING' AND check_count = :checkCount
                  AND ops_alerted_at IS NULL
                """)
                .param("requestId", requestId)
                .param("checkCount", plan.checkCount())
                .param("alertedAt", alertedAt)
                .update();
    }

    @Override
    public int applyIfChecking(String requestId, String paymentId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE arrears_payment
                SET status = 'APPLIED', payment_id = :paymentId, closed_at = :closedAt, next_check_at = NULL
                WHERE request_id = :requestId AND status = 'CHECKING'
                """)
                .param("requestId", requestId)
                .param("paymentId", paymentId)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public void savePaymentItemId(String requestId, String arrearsId, String paymentItemId) {
        jdbc.sql("""
                UPDATE arrears_payment_item SET payment_item_id = :paymentItemId
                WHERE request_id = :requestId AND arrears_id = :arrearsId
                """)
                .param("requestId", requestId)
                .param("arrearsId", arrearsId)
                .param("paymentItemId", paymentItemId)
                .update();
    }

    @Override
    public int endIfChecking(String requestId, String paymentId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE arrears_payment
                SET status = 'ENDED', end_reason = :reason, payment_id = :paymentId, closed_at = :closedAt,
                    next_check_at = NULL
                WHERE request_id = :requestId AND status = 'CHECKING'
                """)
                .param("requestId", requestId)
                .param("reason", ArrearsPaymentEndReason.PAYMENT_NOT_COMPLETED.name())
                .param("paymentId", paymentId)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public Optional<Boolean> endRejectedIfAwaiting(String requestId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE arrears_payment
                SET status = 'ENDED', end_reason = :reason, closed_at = :closedAt, next_check_at = NULL
                WHERE request_id = :requestId AND status = 'CHECKING' AND payment_id IS NULL
                RETURNING is_delay_guided
                """)
                .param("requestId", requestId)
                .param("reason", ArrearsPaymentEndReason.PAYMENT_CREATE_REJECTED.name())
                .param("closedAt", closedAt)
                .query(Boolean.class)
                .optional();
    }
}
