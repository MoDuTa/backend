package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.CheckPlan;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PurchaseOrderRepositoryCustomImpl implements PurchaseOrderRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(PurchaseOrder order) {
        jdbc.sql("""
                INSERT INTO purchase_order
                    (order_id, user_id, tenant_id, request_key, product_id, product_name, policy_version,
                     confirmed_change_seq, price, ride_minutes, valid_days, refund_window_days, partial_refund,
                     status, requested_at, closed_at, next_check_at)
                VALUES (:orderId, :userId, :tenantId, :requestKey, :productId, :productName, :policyVersion,
                        :confirmedChangeSeq, :price, :rideMinutes, :validDays, :refundWindowDays, :partialRefund,
                        :status, :requestedAt, :closedAt, :nextCheckAt)
                """)
                .param("orderId", order.getOrderId())
                .param("userId", order.getUserId())
                .param("tenantId", order.getTenantId())
                .param("requestKey", order.getRequestKey())
                .param("productId", order.getProductId())
                .param("productName", order.getProductName())
                .param("policyVersion", order.getPolicyVersion())
                .param("confirmedChangeSeq", order.getConfirmedChangeSeq())
                .param("price", order.getPrice())
                .param("rideMinutes", order.getRideMinutes())
                .param("validDays", order.getValidDays())
                .param("refundWindowDays", order.getRefundWindowDays())
                .param("partialRefund", order.getPartialRefund().name())
                .param("status", order.getStatus().name())
                .param("requestedAt", order.getRequestedAt())
                .param("closedAt", order.getClosedAt())
                .param("nextCheckAt", order.getNextCheckAt())
                .update();
    }

    @Override
    public int savePaymentIdIfAwaiting(String orderId, String paymentId, OffsetDateTime nextCheckAt) {
        return jdbc.sql("""
                UPDATE purchase_order SET payment_id = :paymentId, check_count = 0,
                    next_check_at = GREATEST(next_check_at, :nextCheckAt)
                WHERE order_id = :orderId AND status = 'PENDING' AND payment_id IS NULL
                """)
                .param("orderId", orderId)
                .param("paymentId", paymentId)
                .param("nextCheckAt", nextCheckAt)
                .update();
    }

    @Override
    public int markDelayGuidedIfAwaiting(String orderId) {
        return jdbc.sql("""
                UPDATE purchase_order SET is_delay_guided = true
                WHERE order_id = :orderId AND status = 'PENDING' AND payment_id IS NULL
                """).param("orderId", orderId).update();
    }

    @Override
    public int startCheckIfUnchanged(PurchaseOrder order, CheckPlan plan) {
        return jdbc.sql("""
                UPDATE purchase_order SET check_count = :checkCount, next_check_at = :nextCheckAt
                WHERE order_id = :orderId AND status = 'PENDING' AND next_check_at = :readNextCheckAt
                  AND check_count = :readCheckCount AND payment_id IS NOT DISTINCT FROM :readPaymentId
                """)
                .param("orderId", order.getOrderId())
                .param("checkCount", plan.checkCount())
                .param("nextCheckAt", plan.nextCheckAt())
                .param("readNextCheckAt", order.getNextCheckAt())
                .param("readCheckCount", order.getCheckCount())
                .param("readPaymentId", order.getPaymentId())
                .update();
    }

    @Override
    public int markOpsAlertedIfUnchanged(String orderId, CheckPlan plan, OffsetDateTime alertedAt) {
        return jdbc.sql("""
                UPDATE purchase_order SET ops_alerted_at = :alertedAt
                WHERE order_id = :orderId AND status = 'PENDING' AND check_count = :checkCount
                  AND ops_alerted_at IS NULL
                """)
                .param("orderId", orderId)
                .param("checkCount", plan.checkCount())
                .param("alertedAt", alertedAt)
                .update();
    }

    @Override
    public int completeIfPending(String orderId, String paymentId, OffsetDateTime paidAt, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE purchase_order
                SET status = 'COMPLETED', payment_id = :paymentId, paid_at = :paidAt, closed_at = :closedAt,
                    next_check_at = NULL
                WHERE order_id = :orderId AND status = 'PENDING'
                """)
                .param("orderId", orderId)
                .param("paymentId", paymentId)
                .param("paidAt", paidAt)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public int cancelIfPending(String orderId, String paymentId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE purchase_order
                SET status = 'CANCELED', cancel_reason = :reason, payment_id = :paymentId, closed_at = :closedAt,
                    next_check_at = NULL
                WHERE order_id = :orderId AND status = 'PENDING'
                """)
                .param("orderId", orderId)
                .param("reason", OrderCancelReason.PAYMENT_NOT_COMPLETED.name())
                .param("paymentId", paymentId)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public Optional<Boolean> cancelRejectedIfAwaiting(String orderId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE purchase_order
                SET status = 'CANCELED', cancel_reason = :reason, closed_at = :closedAt, next_check_at = NULL
                WHERE order_id = :orderId AND status = 'PENDING' AND payment_id IS NULL
                RETURNING is_delay_guided
                """)
                .param("orderId", orderId)
                .param("reason", OrderCancelReason.PAYMENT_CREATE_REJECTED.name())
                .param("closedAt", closedAt)
                .query(Boolean.class)
                .optional();
    }
}
