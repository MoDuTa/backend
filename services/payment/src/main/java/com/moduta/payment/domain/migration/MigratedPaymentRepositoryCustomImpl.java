package com.moduta.payment.domain.migration;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class MigratedPaymentRepositoryCustomImpl implements MigratedPaymentRepositoryCustom {

    private final JdbcClient jdbc;

    /** 유일 제약이 둘이라 어느 쪽인지 정하지 않는다. */
    @Override
    public int insertIfAbsent(MigratedPayment payment) {
        TimePrecision refundPrecision = payment.getRefundCompletedAtPrecision();
        return jdbc.sql("""
                INSERT INTO migrated_payment
                    (payment_id, reflect_request_id, tenant_id, user_id, legacy_org_id, source_system_id,
                     legacy_payment_id, source_pass_id, product_name, amount, closed_at, closed_at_precision, legacy_method, method_type,
                     status, refund_completed_at, refund_completed_at_precision, refund_amount, content_hash,
                     created_at, updated_at)
                VALUES (:paymentId, :reflectRequestId, :tenantId, :userId, :legacyOrgId, :sourceSystemId,
                        :legacyPaymentId, :sourcePassId, :productName, :amount, :closedAt, :closedAtPrecision, :legacyMethod, :methodType,
                        :status, :refundCompletedAt, :refundCompletedAtPrecision, :refundAmount, :contentHash,
                        :savedAt, :savedAt)
                ON CONFLICT DO NOTHING
                """)
                .param("paymentId", payment.getPaymentId())
                .param("reflectRequestId", payment.getReflectRequestId())
                .param("tenantId", payment.getTenantId())
                .param("userId", payment.getUserId())
                .param("legacyOrgId", payment.getLegacyOrgId())
                .param("sourceSystemId", payment.getSourceSystemId())
                .param("legacyPaymentId", payment.getLegacyPaymentId())
                .param("sourcePassId", payment.getSourcePassId())
                .param("productName", payment.getProductName())
                .param("amount", payment.getAmount())
                .param("closedAt", payment.getClosedAt())
                .param("closedAtPrecision", payment.getClosedAtPrecision().name())
                .param("legacyMethod", payment.getLegacyMethod())
                .param("methodType", payment.getMethodType())
                .param("status", payment.getStatus().name())
                .param("refundCompletedAt", payment.getRefundCompletedAt())
                .param("refundCompletedAtPrecision", refundPrecision == null ? null : refundPrecision.name())
                .param("refundAmount", payment.getRefundAmount())
                .param("contentHash", payment.getContentHash())
                .param("savedAt", payment.getSavedAt())
                .update();
    }
}
