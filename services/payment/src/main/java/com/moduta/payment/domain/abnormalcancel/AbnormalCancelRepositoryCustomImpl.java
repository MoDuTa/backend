package com.moduta.payment.domain.abnormalcancel;

import com.moduta.payment.domain.refund.DeclineReason;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;

@RequiredArgsConstructor
class AbnormalCancelRepositoryCustomImpl implements AbnormalCancelRepositoryCustom {

    private static final String IS_PENDING = """
            WHERE payment_id = :paymentId AND tenant_id = :tenantId AND result = 'PENDING'
            """;

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(AbnormalCancel cancel) {
        return jdbc.sql("""
                INSERT INTO abnormal_cancel
                    (payment_id, cancel_id, tenant_id, amount, detected_at, result, next_check_at)
                VALUES (:paymentId, :cancelId, :tenantId, :amount, :detectedAt, :result, :nextCheckAt)
                ON CONFLICT (payment_id) DO NOTHING
                """)
                .param("paymentId", cancel.getPaymentId())
                .param("cancelId", cancel.getCancelId())
                .param("tenantId", cancel.getTenantId())
                .param("amount", cancel.getAmount())
                .param("detectedAt", cancel.getDetectedAt())
                .param("result", cancel.getResult().name())
                .param("nextCheckAt", cancel.getNextCheckAt())
                .update();
    }

    @Override
    public int markCancelRequested(AbnormalCancel cancel, OffsetDateTime requestedAt, OffsetDateTime nextCheckAt) {
        return update(cancel, """
                UPDATE abnormal_cancel SET cancel_requested_at = :requestedAt, next_check_at = :nextCheckAt
                """ + IS_PENDING + """
                AND cancel_requested_at IS NOT DISTINCT FROM CAST(:readRequestedAt AS timestamptz)
                """)
                .param("requestedAt", requestedAt)
                .param("nextCheckAt", nextCheckAt)
                .param("readRequestedAt", cancel.getCancelRequestedAt())
                .update();
    }

    @Override
    public int close(
            AbnormalCancel cancel,
            AbnormalCancelResult result,
            @Nullable DeclineReason declineReason,
            OffsetDateTime closedAt) {
        return update(cancel, """
                UPDATE abnormal_cancel
                SET result = :result, result_at = :closedAt, decline_reason = :declineReason, next_check_at = NULL
                """ + IS_PENDING)
                .param("result", result.name())
                .param("closedAt", closedAt)
                .param("declineReason", declineReason == null ? null : declineReason.name())
                .update();
    }

    @Override
    public int postpone(AbnormalCancel cancel, OffsetDateTime nextCheckAt) {
        return update(cancel, """
                UPDATE abnormal_cancel SET check_count = check_count + 1, next_check_at = :nextCheckAt
                """ + IS_PENDING + "AND check_count = :readCheckCount")
                .param("nextCheckAt", nextCheckAt)
                .param("readCheckCount", cancel.getCheckCount())
                .update();
    }

    @Override
    public int markAlerted(AbnormalCancel cancel, OffsetDateTime alertedAt) {
        return update(cancel, """
                UPDATE abnormal_cancel SET ops_alerted_at = :alertedAt
                """ + IS_PENDING + "AND ops_alerted_at IS NULL")
                .param("alertedAt", alertedAt)
                .update();
    }

    private StatementSpec update(AbnormalCancel cancel, String sql) {
        return jdbc.sql(sql).param("paymentId", cancel.getPaymentId()).param("tenantId", cancel.getTenantId());
    }
}
