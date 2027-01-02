package com.moduta.billing.domain.arrears;

import jakarta.persistence.EntityManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class ArrearsRepositoryCustomImpl implements ArrearsRepositoryCustom {

    private static final String OF_USER = """
            SELECT a FROM Arrears a
            WHERE a.userId = :userId AND (:tenantId IS NULL OR a.tenantId = :tenantId)
              AND (:isUnpaidOnly = false OR a.status = UNPAID)
            """;
    private static final String AFTER_ARREARS = """
             AND (a.tenantId > :afterTenantId
                  OR (a.tenantId = :afterTenantId
                      AND (a.occurredAt > :occurredAt OR (a.occurredAt = :occurredAt AND a.arrearsId > :arrearsId))))
            """;
    private static final String SUM_BY_USER = """
            SELECT user_id,
                   COALESCE(SUM(amount) FILTER (WHERE status = 'UNPAID'), 0) AS unpaid_amount,
                   COUNT(*) FILTER (WHERE status = 'UNPAID') AS unpaid_count,
                   MAX(occurred_at) AS last_occurred_at
            FROM arrears WHERE tenant_id = :tenantId AND %s
            GROUP BY user_id ORDER BY user_id
            """;
    private static final String USERS_OF_PAGE = """
            user_id IN (SELECT DISTINCT user_id FROM arrears
                        WHERE tenant_id = :tenantId AND (NOT :isUnpaidOnly OR status = 'UNPAID')
                          AND user_id > COALESCE(:afterUserId, '')
                        ORDER BY user_id LIMIT :limit)
            """;

    private final JdbcClient jdbc;
    private final EntityManager entityManager;

    @Override
    public void insert(Arrears arrears) {
        jdbc.sql("""
                INSERT INTO arrears
                    (arrears_id, rental_id, user_id, tenant_id, reason, occurred_at, initial_amount, amount, status)
                VALUES (:arrearsId, :rentalId, :userId, :tenantId, :reason, :occurredAt, :initialAmount, :amount, :status)
                """)
                .param("arrearsId", arrears.getArrearsId())
                .param("rentalId", arrears.getRentalId())
                .param("userId", arrears.getUserId())
                .param("tenantId", arrears.getTenantId())
                .param("reason", arrears.getReason())
                .param("occurredAt", arrears.getOccurredAt())
                .param("initialAmount", arrears.getInitialAmount())
                .param("amount", arrears.getAmount())
                .param("status", arrears.getStatus().name())
                .update();
    }

    @Override
    public int claimIfPayable(String arrearsId, String requestId) {
        return jdbc.sql("""
                UPDATE arrears SET active_request_id = :requestId
                WHERE arrears_id = :arrearsId AND status = 'UNPAID' AND active_request_id IS NULL
                """)
                .param("arrearsId", arrearsId)
                .param("requestId", requestId)
                .update();
    }

    @Override
    public int payIfClaimed(String arrearsId, String requestId, Payment payment) {
        return jdbc.sql("""
                UPDATE arrears
                SET status = 'PAID', paid_amount = :amount, payment_id = :paymentId, payment_item_id = :paymentItemId,
                    paid_at = :paidAt, active_request_id = NULL
                WHERE arrears_id = :arrearsId AND status = 'UNPAID' AND active_request_id = :requestId
                """)
                .param("arrearsId", arrearsId)
                .param("requestId", requestId)
                .param("amount", payment.amount())
                .param("paymentId", payment.paymentId())
                .param("paymentItemId", payment.paymentItemId())
                .param("paidAt", payment.paidAt())
                .update();
    }

    @Override
    public int releaseClaimed(String requestId) {
        return jdbc.sql("UPDATE arrears SET active_request_id = NULL WHERE active_request_id = :requestId")
                .param("requestId", requestId)
                .update();
    }

    @Override
    public int reduceIfPayable(String arrearsId, int amount) {
        return jdbc.sql("""
                UPDATE arrears SET amount = :amount
                WHERE arrears_id = :arrearsId AND status = 'UNPAID' AND active_request_id IS NULL AND amount > :amount
                """)
                .param("arrearsId", arrearsId)
                .param("amount", amount)
                .update();
    }

    @Override
    public int cancelIfPayable(String arrearsId, OffsetDateTime canceledAt) {
        return jdbc.sql("""
                UPDATE arrears SET amount = 0, status = 'CANCELED', canceled_at = :canceledAt
                WHERE arrears_id = :arrearsId AND status = 'UNPAID' AND active_request_id IS NULL
                """)
                .param("arrearsId", arrearsId)
                .param("canceledAt", canceledAt)
                .update();
    }

    @Override
    public int reduceIfPaid(String arrearsId, int amount, int refundAmount) {
        return jdbc.sql("""
                UPDATE arrears
                SET amount = :amount, refund_requested_total = refund_requested_total + :refundAmount
                WHERE arrears_id = :arrearsId AND status = 'PAID'
                  AND refund_requested_total + :refundAmount <= paid_amount
                """)
                .param("arrearsId", arrearsId)
                .param("amount", amount)
                .param("refundAmount", refundAmount)
                .update();
    }

    @Override
    public int addRefundedIfRequested(String rentalId, int refundedAmount) {
        return jdbc.sql("""
                UPDATE arrears SET refunded_total = refunded_total + :refundedAmount
                WHERE rental_id = :rentalId AND refunded_total + :refundedAmount <= refund_requested_total
                """)
                .param("rentalId", rentalId)
                .param("refundedAmount", refundedAmount)
                .update();
    }

    @Override
    public List<Arrears> findOfUser(
            String userId,
            @Nullable String tenantId,
            boolean isUnpaidOnly,
            @Nullable ArrearsPosition after,
            int limit) {
        String position = after == null ? "" : AFTER_ARREARS;
        var query = entityManager
                .createQuery(OF_USER + position + " ORDER BY a.tenantId, a.occurredAt, a.arrearsId", Arrears.class)
                .setParameter("userId", userId)
                .setParameter("tenantId", tenantId)
                .setParameter("isUnpaidOnly", isUnpaidOnly)
                .setMaxResults(limit);
        if (after != null) {
            query.setParameter("afterTenantId", after.tenantId())
                    .setParameter("occurredAt", after.occurredAt())
                    .setParameter("arrearsId", after.arrearsId());
        }
        return query.getResultList();
    }

    @Override
    public List<UserUnpaidTotal> sumByUser(
            String tenantId, boolean isUnpaidOnly, @Nullable String afterUserId, int limit) {
        return jdbc.sql(SUM_BY_USER.formatted(USERS_OF_PAGE))
                .param("tenantId", tenantId)
                .param("isUnpaidOnly", isUnpaidOnly)
                .param("afterUserId", afterUserId, Types.VARCHAR)
                .param("limit", limit)
                .query(ArrearsRepositoryCustomImpl::toUserTotal)
                .list();
    }

    @Override
    public Optional<UserUnpaidTotal> sumOfUser(String tenantId, String userId) {
        return jdbc.sql(SUM_BY_USER.formatted("user_id = :userId"))
                .param("tenantId", tenantId)
                .param("userId", userId)
                .query(ArrearsRepositoryCustomImpl::toUserTotal)
                .optional();
    }

    private static UserUnpaidTotal toUserTotal(ResultSet rs, int row) throws SQLException {
        return new UserUnpaidTotal(
                rs.getString("user_id"),
                rs.getLong("unpaid_amount"),
                rs.getLong("unpaid_count"),
                rs.getObject("last_occurred_at", OffsetDateTime.class));
    }
}
