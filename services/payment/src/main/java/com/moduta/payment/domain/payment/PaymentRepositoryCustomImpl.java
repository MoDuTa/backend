package com.moduta.payment.domain.payment;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;

@RequiredArgsConstructor
class PaymentRepositoryCustomImpl implements PaymentRepositoryCustom {

    private static final String IS_SAME_PAYMENT = """
            WHERE payment_id = :paymentId AND tenant_id = :tenantId
            """;

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(Payment payment) {
        return jdbc.sql("""
                INSERT INTO payment
                    (payment_id, source_type, source_id, tenant_id, user_id, amount, card_amount, status, expires_at)
                VALUES (:paymentId, :sourceType, :sourceId, :tenantId, :userId, :amount, :cardAmount, :status, :expiresAt)
                ON CONFLICT (source_type, source_id) DO NOTHING
                """)
                .param("paymentId", payment.getPaymentId())
                .param("sourceType", payment.getSourceType().name())
                .param("sourceId", payment.getSourceId())
                .param("tenantId", payment.getTenantId())
                .param("userId", payment.getUserId())
                .param("amount", payment.getAmount())
                .param("cardAmount", payment.getCardAmount())
                .param("status", payment.getStatus().name())
                .param("expiresAt", payment.getExpiresAt())
                .update();
    }

    @Override
    public int expire(Payment payment, OffsetDateTime closedAt) {
        return update(payment, """
                UPDATE payment SET status = 'EXPIRED', closed_at = :closedAt
                """ + IS_SAME_PAYMENT + "AND status = 'PENDING' AND request_seq = :readRequestSeq")
                .param("closedAt", closedAt)
                .param("readRequestSeq", payment.getRequestSeq())
                .update();
    }

    @Override
    public int closeApproving(
            Payment payment,
            PaymentStatus result,
            @Nullable FailReason failReason,
            @Nullable OffsetDateTime lateCheckAt,
            OffsetDateTime closedAt) {
        return update(payment, """
                UPDATE payment
                SET status = :result, fail_reason = :failReason, closed_at = :closedAt,
                    next_check_at = NULL, late_check_at = :lateCheckAt
                """ + IS_SAME_PAYMENT + "AND status = 'APPROVING'")
                .param("result", result.name())
                .param("failReason", failReason == null ? null : failReason.name())
                .param("closedAt", closedAt)
                .param("lateCheckAt", lateCheckAt)
                .update();
    }

    @Override
    public int postponeCheck(Payment payment, OffsetDateTime nextCheckAt) {
        return update(payment, """
                UPDATE payment SET check_count = check_count + 1, next_check_at = :nextCheckAt
                """ + IS_SAME_PAYMENT + "AND status = 'APPROVING' AND check_count = :readCheckCount")
                .param("nextCheckAt", nextCheckAt)
                .param("readCheckCount", payment.getCheckCount())
                .update();
    }

    @Override
    public int postponeLateCheck(Payment payment, OffsetDateTime lateCheckAt) {
        return update(
                        payment,
                        """
                UPDATE payment SET check_count = check_count + 1, late_check_at = :lateCheckAt
                """ + IS_SAME_PAYMENT + "AND late_check_at IS NOT NULL AND check_count = :readCheckCount")
                .param("lateCheckAt", lateCheckAt)
                .param("readCheckCount", payment.getCheckCount())
                .update();
    }

    @Override
    public int finishLateCheck(Payment payment) {
        return update(payment, """
                UPDATE payment SET late_check_at = NULL
                """ + IS_SAME_PAYMENT + "AND late_check_at IS NOT NULL")
                .update();
    }

    @Override
    public int markAlerted(Payment payment, OffsetDateTime alertedAt) {
        return update(payment, """
                UPDATE payment SET ops_alerted_at = :alertedAt
                """ + IS_SAME_PAYMENT + "AND ops_alerted_at IS NULL")
                .param("alertedAt", alertedAt)
                .update();
    }

    private StatementSpec update(Payment payment, String sql) {
        return jdbc.sql(sql).param("paymentId", payment.getPaymentId()).param("tenantId", payment.getTenantId());
    }
}
