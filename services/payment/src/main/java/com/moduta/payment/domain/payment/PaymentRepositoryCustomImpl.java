package com.moduta.payment.domain.payment;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PaymentRepositoryCustomImpl implements PaymentRepositoryCustom {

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
}
