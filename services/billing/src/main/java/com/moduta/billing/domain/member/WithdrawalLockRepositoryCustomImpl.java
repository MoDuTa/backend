package com.moduta.billing.domain.member;

import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class WithdrawalLockRepositoryCustomImpl implements WithdrawalLockRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(WithdrawalLock lock) {
        jdbc.sql("""
                INSERT INTO withdrawal_lock
                    (user_id, withdrawal_request_id, status, accepted_at, remaining_pass_count)
                VALUES (:userId, :withdrawalRequestId, :status, :acceptedAt, :remainingPassCount)
                """)
                .param("userId", lock.getUserId())
                .param("withdrawalRequestId", lock.getWithdrawalRequestId())
                .param("status", lock.getStatus().name())
                .param("acceptedAt", lock.getAcceptedAt())
                .param("remainingPassCount", lock.getRemainingPassCount())
                .update();
    }

    @Override
    public int closeIfProcessing(
            String userId, String withdrawalRequestId, WithdrawalLockStatus closedStatus, OffsetDateTime closedAt) {
        return jdbc.sql("""
                UPDATE withdrawal_lock SET status = :closedStatus, closed_at = :closedAt
                WHERE user_id = :userId AND withdrawal_request_id = :withdrawalRequestId AND status = 'PROCESSING'
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("closedStatus", closedStatus.name())
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public int insertCanceledIfAbsent(String userId, String withdrawalRequestId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                INSERT INTO withdrawal_lock (user_id, withdrawal_request_id, status, closed_at)
                VALUES (:userId, :withdrawalRequestId, 'CANCELED', :closedAt)
                ON CONFLICT (user_id, withdrawal_request_id) DO NOTHING
                """)
                .param("userId", userId)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("closedAt", closedAt)
                .update();
    }

    @Override
    public List<WithdrawalBlock> findBlocks(String userId) {
        return jdbc
                .sql("""
                SELECT reason, count(*) AS count
                FROM (SELECT 'ARREARS' AS reason FROM arrears WHERE user_id = :userId AND status = 'UNPAID'
                      UNION ALL
                      SELECT 'ORDER_PENDING' FROM purchase_order WHERE user_id = :userId AND status = 'PENDING'
                      UNION ALL
                      SELECT 'ARREARS_PAYMENT_CHECKING' FROM arrears_payment
                      WHERE user_id = :userId AND status = 'CHECKING'
                      UNION ALL
                      SELECT 'PASS_REFUND_CHECKING' FROM pass_refund WHERE user_id = :userId AND status = 'CHECKING'
                      UNION ALL
                      SELECT 'DIFF_REFUND_OPEN' FROM charge_correction
                      WHERE user_id = :userId AND status IN ('REFUND_WAIT', 'MANUAL')) open_charge
                GROUP BY reason
                """)
                .param("userId", userId)
                .query((rs, row) ->
                        new WithdrawalBlock(WithdrawalBlock.Reason.valueOf(rs.getString("reason")), rs.getInt("count")))
                .stream()
                .sorted(Comparator.comparing(WithdrawalBlock::reason))
                .toList();
    }
}
