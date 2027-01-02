package com.moduta.billing.domain.pass;

import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import jakarta.persistence.EntityManager;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PassRepositoryCustomImpl implements PassRepositoryCustom {

    private static final String PAST = """
            SELECT p FROM Pass p
            WHERE p.userId = :userId AND (:tenantId IS NULL OR p.tenantId = :tenantId)
              AND (p.status IN (REFUNDED, VOID) OR (p.status = ISSUED AND p.expiresAt <= :now))
            """;

    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    @Override
    public void insert(Pass pass) {
        @Nullable PartialRefund partialRefund = pass.getPartialRefund();
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, order_id, succession_request_id, payment_id,
                     payment_item_id, product_name, price, ride_minutes, valid_days, refund_window_days,
                     partial_refund, paid_at, issued_at, started_at, expires_at, is_expiry_fixed, status)
                VALUES (:passId, :userId, :tenantId, :issueType, :orderId, :successionRequestId, :paymentId,
                        :paymentItemId, :productName, :price, :rideMinutes, :validDays, :refundWindowDays,
                        :partialRefund, :paidAt, :issuedAt, :startedAt, :expiresAt, :isExpiryFixed, :status)
                """)
                .param("passId", pass.getPassId())
                .param("userId", pass.getUserId())
                .param("tenantId", pass.getTenantId())
                .param("issueType", pass.getIssueType().name())
                .param("orderId", pass.getOrderId())
                .param("successionRequestId", pass.getSuccessionRequestId())
                .param("paymentId", pass.getPaymentId())
                .param("paymentItemId", pass.getPaymentItemId())
                .param("productName", pass.getProductName())
                .param("price", pass.getPrice())
                .param("rideMinutes", pass.getRideMinutes())
                .param("validDays", pass.getValidDays())
                .param("refundWindowDays", pass.getRefundWindowDays())
                .param("partialRefund", partialRefund == null ? null : partialRefund.name())
                .param("paidAt", pass.getPaidAt())
                .param("issuedAt", pass.getIssuedAt())
                .param("startedAt", pass.getStartedAt())
                .param("expiresAt", pass.getExpiresAt())
                .param("isExpiryFixed", pass.isExpiryFixed())
                .param("status", pass.getStatus().name())
                .update();
    }

    @Override
    public void refreshPeriod(String passId) {
        jdbc.sql("""
                UPDATE pass p
                SET valid_use_count = used.count,
                    started_at = CASE WHEN p.is_expiry_fixed THEN p.started_at ELSE used.first_started_at END,
                    expires_at = CASE WHEN p.is_expiry_fixed THEN p.expires_at
                                      ELSE used.first_started_at + p.valid_days * interval '24 hours' END
                FROM (SELECT count(*) AS count, min(ride_started_at) AS first_started_at
                      FROM pass_usage WHERE pass_id = :passId AND status = 'USED') used
                WHERE p.pass_id = :passId
                """).param("passId", passId).update();
    }

    @Override
    public void voidUnexpired(String userId, OffsetDateTime confirmedAt) {
        jdbc.sql("""
                UPDATE pass SET status = 'VOID', ended_at = :confirmedAt
                WHERE user_id = :userId AND status = 'ISSUED' AND (expires_at IS NULL OR expires_at > :confirmedAt)
                """).param("userId", userId).param("confirmedAt", confirmedAt).update();
    }

    @Override
    public void voidIfUnexpiredAtWithdrawal(String passId) {
        jdbc.sql("""
                UPDATE pass p SET status = 'VOID', ended_at = w.closed_at
                FROM withdrawal_lock w
                WHERE p.pass_id = :passId AND p.status = 'ISSUED'
                  AND w.user_id = p.user_id AND w.status = 'CONFIRMED'
                  AND (p.expires_at IS NULL OR p.expires_at > w.closed_at)
                """).param("passId", passId).update();
    }

    @Override
    public int startRefundIfIssued(String passId) {
        return jdbc.sql("UPDATE pass SET status = 'REFUNDING' WHERE pass_id = :passId AND status = 'ISSUED'")
                .param("passId", passId)
                .update();
    }

    @Override
    public int refundIfRefunding(String passId, OffsetDateTime refundedAt) {
        return jdbc.sql("""
                UPDATE pass SET status = 'REFUNDED', ended_at = :refundedAt
                WHERE pass_id = :passId AND status = 'REFUNDING'
                """)
                .param("passId", passId)
                .param("refundedAt", refundedAt)
                .update();
    }

    @Override
    public int restoreIfRefunding(String passId) {
        return jdbc.sql("UPDATE pass SET status = 'ISSUED' WHERE pass_id = :passId AND status = 'REFUNDING'")
                .param("passId", passId)
                .update();
    }

    @Override
    public List<Pass> findPast(
            String userId, @Nullable String tenantId, OffsetDateTime now, @Nullable IssuedPosition after, int limit) {
        String position =
                after == null ? "" : "AND (p.issuedAt < :issuedAt OR (p.issuedAt = :issuedAt AND p.passId < :passId))";
        var query = entityManager
                .createQuery(PAST + position + " ORDER BY p.issuedAt DESC, p.passId DESC", Pass.class)
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .setParameter("now", now)
                .setMaxResults(limit);
        if (after != null) {
            query.setParameter("issuedAt", after.issuedAt()).setParameter("passId", after.passId());
        }
        return query.getResultList();
    }

    /** 회원 번호는 비어 있지 않으므로 빈 문자열 다음이 처음이다. */
    @Override
    public List<TenantPassHolder> findHolders(
            String tenantId, @Nullable String afterUserId, OffsetDateTime now, int limit) {
        return jdbc.sql("""
                SELECT DISTINCT ON (user_id) user_id, pass_id FROM pass
                WHERE tenant_id = :tenantId AND user_id > :after AND status IN ('ISSUED', 'REFUNDING')
                  AND (status = 'REFUNDING' OR expires_at IS NULL OR expires_at > :now)
                ORDER BY user_id, CASE WHEN status = 'REFUNDING' THEN 1 ELSE 0 END, expires_at NULLS LAST, issued_at, pass_id
                LIMIT :limit
                """)
                .param("tenantId", tenantId)
                .param("after", afterUserId == null ? "" : afterUserId)
                .param("now", now)
                .param("limit", limit)
                .query((rs, row) -> new TenantPassHolder(rs.getString("user_id"), rs.getString("pass_id")))
                .list();
    }
}
