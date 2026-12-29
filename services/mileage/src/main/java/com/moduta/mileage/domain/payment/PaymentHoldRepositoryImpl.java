package com.moduta.mileage.domain.payment;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-07·08·11 결제 마일리지 보류·확정·복구·환불 대조 저장소 구현. */
@Repository
@RequiredArgsConstructor
class PaymentHoldRepositoryImpl implements PaymentHoldRepository {

    private final JdbcClient jdbc;

    @Override
    public MileageAccountRow lockOrCreateAccount(String userId) {
        jdbc.sql("""
                        INSERT INTO mileage_account (
                            user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn
                        )
                        VALUES (:uid, 0, 0, 0, 0, false)
                        ON CONFLICT (user_id) DO NOTHING
                        """).param("uid", userId).update();
        return jdbc.sql("""
                        SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated, is_withdrawn
                        FROM mileage_account
                        WHERE user_id = :uid
                        FOR UPDATE
                        """)
                .param("uid", userId)
                .query(PaymentHoldRepositoryImpl::mapAccount)
                .single();
    }

    @Override
    public boolean insertPaymentMileageIfAbsent(String paymentId, String userId, String tenantId, long latestSeq) {
        int inserted = jdbc.sql("""
                        INSERT INTO payment_mileage (payment_id, user_id, tenant_id, latest_seq, is_closed)
                        VALUES (:pid, :uid, :tid, :seq, false)
                        ON CONFLICT (payment_id) DO NOTHING
                        """)
                .param("pid", paymentId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("seq", latestSeq)
                .update();
        return inserted == 1;
    }

    @Override
    public Optional<PaymentMileageRow> lockPaymentMileage(String paymentId) {
        return jdbc.sql("""
                        SELECT payment_id, user_id, tenant_id, latest_seq, is_closed, pay_result, final_seq
                        FROM payment_mileage
                        WHERE payment_id = :pid
                        FOR UPDATE
                        """)
                .param("pid", paymentId)
                .query(PaymentHoldRepositoryImpl::mapPaymentMileage)
                .optional();
    }

    @Override
    public boolean advanceLatestSeqIfOpen(String paymentId, long newSeq) {
        int updated = jdbc.sql("""
                        UPDATE payment_mileage
                        SET latest_seq = :seq
                        WHERE payment_id = :pid
                          AND NOT is_closed
                          AND latest_seq < :seq
                        """).param("seq", newSeq).param("pid", paymentId).update();
        return updated == 1;
    }

    @Override
    public boolean closePaymentIfOpen(
            String paymentId,
            String payResult,
            @Nullable Long finalSeq,
            String closedBy,
            Instant closedAt,
            long minLatestSeq) {
        int updated = jdbc.sql("""
                        UPDATE payment_mileage
                        SET is_closed = true,
                            pay_result = :payResult,
                            final_seq = :finalSeq,
                            closed_by = :closedBy,
                            closed_at = :closedAt,
                            latest_seq = GREATEST(latest_seq, :minLatestSeq)
                        WHERE payment_id = :pid
                          AND NOT is_closed
                        """)
                .param("payResult", payResult)
                .param("finalSeq", finalSeq)
                .param("closedBy", closedBy)
                .param("closedAt", Timestamp.from(closedAt))
                .param("minLatestSeq", minLatestSeq)
                .param("pid", paymentId)
                .update();
        return updated == 1;
    }

    @Override
    public Optional<PaymentHoldRow> findHold(String paymentId, long requestSeq) {
        return jdbc.sql("""
                        SELECT payment_id, request_seq, user_id, tenant_id, amount,
                               migrated_amount, earned_amount, status, reject_reason,
                               close_cause, held_at, check_count
                        FROM payment_hold
                        WHERE payment_id = :pid
                          AND request_seq = :seq
                        """)
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .query(PaymentHoldRepositoryImpl::mapHold)
                .optional();
    }

    @Override
    public Optional<PaymentHoldRow> findActiveHold(String paymentId) {
        return jdbc.sql("""
                        SELECT payment_id, request_seq, user_id, tenant_id, amount,
                               migrated_amount, earned_amount, status, reject_reason,
                               close_cause, held_at, check_count
                        FROM payment_hold
                        WHERE payment_id = :pid
                          AND status = 'HELD'
                        """)
                .param("pid", paymentId)
                .query(PaymentHoldRepositoryImpl::mapHold)
                .optional();
    }

    @Override
    public void insertHeld(
            String paymentId,
            long requestSeq,
            String userId,
            String tenantId,
            int amount,
            int migratedAmount,
            int earnedAmount,
            Instant heldAt,
            Instant nextCheckAt) {
        jdbc.sql("""
                        INSERT INTO payment_hold (
                            payment_id, request_seq, user_id, tenant_id, amount,
                            migrated_amount, earned_amount, status, held_at, check_count, next_check_at
                        )
                        VALUES (
                            :pid, :seq, :uid, :tid, :amt,
                            :mig, :earn, 'HELD', :heldAt, 0, :nextCheckAt
                        )
                        """)
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", amount)
                .param("mig", migratedAmount)
                .param("earn", earnedAmount)
                .param("heldAt", Timestamp.from(heldAt))
                .param("nextCheckAt", Timestamp.from(nextCheckAt))
                .update();
    }

    @Override
    public void insertRejected(
            String paymentId, long requestSeq, String userId, String tenantId, int amount, String rejectReason) {
        jdbc.sql("""
                        INSERT INTO payment_hold (
                            payment_id, request_seq, user_id, tenant_id, amount,
                            migrated_amount, earned_amount, status, reject_reason, check_count
                        )
                        VALUES (
                            :pid, :seq, :uid, :tid, :amt,
                            0, 0, 'REJECTED', :reason, 0
                        )
                        """)
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", amount)
                .param("reason", rejectReason)
                .update();
    }

    @Override
    public void confirmHold(String paymentId, long requestSeq, Instant closedAt) {
        jdbc.sql("""
                        UPDATE payment_hold
                        SET status = 'CONFIRMED',
                            close_cause = 'PAY_SUCCESS',
                            closed_at = :closedAt,
                            next_check_at = NULL
                        WHERE payment_id = :pid
                          AND request_seq = :seq
                          AND status = 'HELD'
                        """)
                .param("closedAt", Timestamp.from(closedAt))
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .update();
    }

    @Override
    public void releaseHold(String paymentId, long requestSeq, String closeCause, Instant closedAt) {
        jdbc.sql("""
                        UPDATE payment_hold
                        SET status = 'RELEASED',
                            close_cause = :cause,
                            closed_at = :closedAt,
                            next_check_at = NULL
                        WHERE payment_id = :pid
                          AND request_seq = :seq
                          AND status = 'HELD'
                        """)
                .param("cause", closeCause)
                .param("closedAt", Timestamp.from(closedAt))
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .update();
    }

    @Override
    public void bumpNextCheck(String paymentId, long requestSeq, int expectedCheckCount, Instant nextCheckAt) {
        // ERD 3.19: ShedLock 해제 후 겹친 실행이 확인 횟수를 두 번 올리지 않도록 check_count 조건을 함께 건다
        jdbc.sql("""
                        UPDATE payment_hold
                        SET check_count = check_count + 1,
                            next_check_at = :nextCheckAt
                        WHERE payment_id = :pid
                          AND request_seq = :seq
                          AND status = 'HELD'
                          AND check_count = :expectedCount
                        """)
                .param("nextCheckAt", Timestamp.from(nextCheckAt))
                .param("pid", paymentId)
                .param("seq", requestSeq)
                .param("expectedCount", expectedCheckCount)
                .update();
    }

    @Override
    public List<DueHoldRow> findDueHeldPaymentsRoundRobin(Instant now, int limit) {
        return jdbc.sql("""
                        SELECT payment_id, request_seq, user_id, tenant_id, check_count
                        FROM (
                            SELECT payment_id, request_seq, user_id, tenant_id, check_count, next_check_at,
                                   ROW_NUMBER() OVER (PARTITION BY tenant_id ORDER BY next_check_at ASC, payment_id ASC) AS rn
                            FROM payment_hold
                            WHERE status = 'HELD'
                              AND next_check_at <= :now
                        ) ranked
                        ORDER BY rn ASC, next_check_at ASC, payment_id ASC
                        LIMIT :lim
                        """)
                .param("now", Timestamp.from(now))
                .param("lim", limit)
                .query(PaymentHoldRepositoryImpl::mapDueHold)
                .list();
    }

    @Override
    public void addHoldToAccount(String userId, int earnedDelta, int migratedDelta) {
        jdbc.sql("""
                        UPDATE mileage_account
                        SET held_earned = held_earned + :earn,
                            held_migrated = held_migrated + :mig
                        WHERE user_id = :uid
                        """)
                .param("earn", earnedDelta)
                .param("mig", migratedDelta)
                .param("uid", userId)
                .update();
    }

    @Override
    public void confirmHoldDeduction(String userId, int earnedAmount, int migratedAmount) {
        jdbc.sql("""
                        UPDATE mileage_account
                        SET earned_balance = earned_balance - :earn,
                            migrated_balance = migrated_balance - :mig,
                            held_earned = held_earned - :earn,
                            held_migrated = held_migrated - :mig
                        WHERE user_id = :uid
                        """)
                .param("earn", earnedAmount)
                .param("mig", migratedAmount)
                .param("uid", userId)
                .update();
    }

    @Override
    public void releaseHoldOnly(String userId, int earnedAmount, int migratedAmount) {
        jdbc.sql("""
                        UPDATE mileage_account
                        SET held_earned = held_earned - :earn,
                            held_migrated = held_migrated - :mig
                        WHERE user_id = :uid
                        """)
                .param("earn", earnedAmount)
                .param("mig", migratedAmount)
                .param("uid", userId)
                .update();
    }

    @Override
    public void expireHeldForWithdrawn(String userId, int earnedAmount, int migratedAmount) {
        // ck_acct_withdrawn: 탈퇴 회원은 earned_balance = held_earned, migrated_balance = held_migrated를 유지해야 한다
        jdbc.sql("""
                        UPDATE mileage_account
                        SET earned_balance = earned_balance - :earn,
                            migrated_balance = migrated_balance - :mig,
                            held_earned = held_earned - :earn,
                            held_migrated = held_migrated - :mig
                        WHERE user_id = :uid
                        """)
                .param("earn", earnedAmount)
                .param("mig", migratedAmount)
                .param("uid", userId)
                .update();
    }

    @Override
    public void addRefundRestoreToAccount(String userId, int earnedDelta, int migratedDelta) {
        jdbc.sql("""
                        UPDATE mileage_account
                        SET earned_balance = earned_balance + :earn,
                            migrated_balance = migrated_balance + :mig
                        WHERE user_id = :uid
                        """)
                .param("earn", earnedDelta)
                .param("mig", migratedDelta)
                .param("uid", userId)
                .update();
    }

    @Override
    public boolean insertUseLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount,
                            earned_delta, migrated_delta, occurred_at, payment_id
                        )
                        VALUES (
                            :eid, :uid, :tid, 'USE', :amt,
                            :earnDelta, :migDelta, :occ, :pid
                        )
                        ON CONFLICT (payment_id) WHERE entry_type = 'USE' DO NOTHING
                        """)
                .param("eid", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", -totalAmount)
                .param("earnDelta", -earnedAmount)
                .param("migDelta", -migratedAmount)
                .param("occ", Timestamp.from(occurredAt))
                .param("pid", paymentId)
                .update();
        return inserted == 1;
    }

    @Override
    public Optional<UseBreakdown> findUseBreakdown(String paymentId) {
        return jdbc.sql("""
                        SELECT -earned_delta AS earned_used, -migrated_delta AS migrated_used
                        FROM mileage_ledger
                        WHERE payment_id = :pid
                          AND entry_type = 'USE'
                        """)
                .param("pid", paymentId)
                .query(PaymentHoldRepositoryImpl::mapUseBreakdown)
                .optional();
    }

    @Override
    public int sumRestoredEarnedByPayment(String paymentId) {
        Integer sum = jdbc.sql("""
                        SELECT COALESCE(SUM(ABS(earned_delta)), 0)
                        FROM mileage_ledger
                        WHERE payment_id = :pid
                          AND refund_reason_id IS NOT NULL
                        """).param("pid", paymentId).query(Integer.class).single();
        return sum == null ? 0 : sum;
    }

    @Override
    public Optional<Integer> findRefundLedgerAbsAmount(String refundReasonId) {
        return jdbc.sql("""
                        SELECT ABS(amount)
                        FROM mileage_ledger
                        WHERE refund_reason_id = :rrid
                        """).param("rrid", refundReasonId).query(Integer.class).optional();
    }

    @Override
    public boolean insertRefundRestoreLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedDelta,
            int migratedDelta,
            Instant occurredAt,
            String paymentId,
            String refundReasonId,
            Instant refundCompletedAt) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount,
                            earned_delta, migrated_delta, occurred_at,
                            payment_id, refund_reason_id, refund_completed_at
                        )
                        VALUES (
                            :eid, :uid, :tid, 'REFUND_RESTORE', :amt,
                            :earnDelta, :migDelta, :occ,
                            :pid, :rrid, :completedAt
                        )
                        ON CONFLICT (refund_reason_id) WHERE refund_reason_id IS NOT NULL DO NOTHING
                        """)
                .param("eid", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", totalAmount)
                .param("earnDelta", earnedDelta)
                .param("migDelta", migratedDelta)
                .param("occ", Timestamp.from(occurredAt))
                .param("pid", paymentId)
                .param("rrid", refundReasonId)
                .param("completedAt", Timestamp.from(refundCompletedAt))
                .update();
        return inserted == 1;
    }

    @Override
    public boolean insertHoldExpireLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount,
                            earned_delta, migrated_delta, occurred_at, payment_id, expire_cause
                        )
                        VALUES (
                            :eid, :uid, :tid, 'EXPIRE', :amt,
                            :earnDelta, :migDelta, :occ, :pid, 'HOLD'
                        )
                        ON CONFLICT (payment_id) WHERE expire_cause = 'HOLD' DO NOTHING
                        """)
                .param("eid", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", -totalAmount)
                .param("earnDelta", -earnedAmount)
                .param("migDelta", -migratedAmount)
                .param("occ", Timestamp.from(occurredAt))
                .param("pid", paymentId)
                .update();
        return inserted == 1;
    }

    @Override
    public boolean insertRefundExpireLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId,
            String refundReasonId,
            Instant refundCompletedAt) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, tenant_id, entry_type, amount,
                            earned_delta, migrated_delta, occurred_at,
                            payment_id, refund_reason_id, refund_completed_at, expire_cause
                        )
                        VALUES (
                            :eid, :uid, :tid, 'EXPIRE', :amt,
                            :earnDelta, :migDelta, :occ,
                            :pid, :rrid, :completedAt, 'REFUND'
                        )
                        ON CONFLICT (refund_reason_id) WHERE refund_reason_id IS NOT NULL DO NOTHING
                        """)
                .param("eid", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amt", -totalAmount)
                .param("earnDelta", -earnedAmount)
                .param("migDelta", -migratedAmount)
                .param("occ", Timestamp.from(occurredAt))
                .param("pid", paymentId)
                .param("rrid", refundReasonId)
                .param("completedAt", Timestamp.from(refundCompletedAt))
                .update();
        return inserted == 1;
    }

    @Override
    public void addTenantMonthUsage(LocalDate targetMonth, String tenantId, long delta) {
        jdbc.sql("""
                        INSERT INTO tenant_month_usage (target_month, tenant_id, used_total)
                        VALUES (:month, :tid, :delta)
                        ON CONFLICT (target_month, tenant_id) DO UPDATE
                        SET used_total = tenant_month_usage.used_total + EXCLUDED.used_total
                        """)
                .param("month", Date.valueOf(targetMonth))
                .param("tid", tenantId)
                .param("delta", delta)
                .update();
    }

    @Override
    public void addAnnualExpiredEarned(int fiscalYear, long delta) {
        if (delta <= 0) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO annual_budget (fiscal_year, total_budget, expired_earned_total)
                        VALUES (:year, NULL, :delta)
                        ON CONFLICT (fiscal_year) DO UPDATE
                        SET expired_earned_total = annual_budget.expired_earned_total + EXCLUDED.expired_earned_total
                        """).param("year", fiscalYear).param("delta", delta).update();
    }

    @Override
    public void distributeWithdrawnMigratedExpiration(String userId, long migratedExpiredAmount) {
        if (migratedExpiredAmount <= 0) {
            return;
        }
        // D-MIL-43: 이관 기록의 current_points 비율로 분배하고 1P 미만 끝수는 가장 최근 stored_at 기록에 붙인다
        List<MigrationShareRow> rows = jdbc.sql("""
                        SELECT migration_id, tenant_id, current_points
                        FROM migration
                        WHERE user_id = :uid
                          AND current_points > 0
                        ORDER BY stored_at DESC, migration_id DESC
                        """)
                .param("uid", userId)
                .query(PaymentHoldRepositoryImpl::mapMigrationShare)
                .list();
        if (rows.isEmpty()) {
            return;
        }
        long totalPoints = 0L;
        for (MigrationShareRow r : rows) {
            totalPoints += r.currentPoints();
        }
        if (totalPoints <= 0L) {
            return;
        }
        long distributed = 0L;
        long[] shares = new long[rows.size()];
        java.math.BigInteger expiredBig = java.math.BigInteger.valueOf(migratedExpiredAmount);
        java.math.BigInteger totalBig = java.math.BigInteger.valueOf(totalPoints);
        for (int i = 0; i < rows.size(); i++) {
            shares[i] = expiredBig
                    .multiply(java.math.BigInteger.valueOf(rows.get(i).currentPoints()))
                    .divide(totalBig)
                    .longValueExact();
            distributed += shares[i];
        }
        shares[0] += (migratedExpiredAmount - distributed);

        // 기관 집계 행 잠금 순서를 tenant_id 오름차순으로 고정해 동시 종결 교착을 방지한다
        java.util.Map<String, Long> tenantShares = new java.util.TreeMap<>();
        for (int i = 0; i < rows.size(); i++) {
            if (shares[i] <= 0L) {
                continue;
            }
            MigrationShareRow row = rows.get(i);
            jdbc.sql("""
                            UPDATE migration
                            SET status = 'EXPIRED',
                                expired_at = COALESCE(expired_at, now()),
                                expired_amount = expired_amount + :share
                            WHERE migration_id = :mid
                            """)
                    .param("share", shares[i])
                    .param("mid", row.migrationId())
                    .update();
            tenantShares.merge(row.tenantId(), shares[i], Long::sum);
        }
        for (java.util.Map.Entry<String, Long> entry : tenantShares.entrySet()) {
            jdbc.sql("""
                            INSERT INTO migration_tenant_total (tenant_id, migrated_total, expired_total)
                            VALUES (:tid, 0, :share)
                            ON CONFLICT (tenant_id) DO UPDATE
                            SET expired_total = migration_tenant_total.expired_total + EXCLUDED.expired_total
                            """)
                    .param("tid", entry.getKey())
                    .param("share", entry.getValue())
                    .update();
        }
    }

    @Override
    public LocalRefundSummary summarizeLocalRefunds(String tenantId, Instant fromInclusive, Instant toExclusive) {
        return jdbc.sql("""
                        SELECT COUNT(*) AS refund_count,
                               COALESCE(SUM(ABS(amount)), 0) AS restore_sum
                        FROM mileage_ledger
                        WHERE tenant_id = :tid
                          AND refund_reason_id IS NOT NULL
                          AND refund_completed_at >= :fromTs
                          AND refund_completed_at < :toTs
                        """)
                .param("tid", tenantId)
                .param("fromTs", Timestamp.from(fromInclusive))
                .param("toTs", Timestamp.from(toExclusive))
                .query(PaymentHoldRepositoryImpl::mapLocalRefundSummary)
                .single();
    }

    @Override
    public Optional<LocalDate> findMaxRefundReconcileDate(String tenantId) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM refund_reconcile
                        WHERE tenant_id = :tid
                        ORDER BY target_date DESC
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .query((rs, i) -> rs.getDate("target_date").toLocalDate())
                .optional();
    }

    @Override
    public void upsertRefundReconcilePendingIfAbsent(String tenantId, LocalDate targetDate) {
        jdbc.sql("""
                        INSERT INTO refund_reconcile (tenant_id, target_date, status, filled_count)
                        VALUES (:tid, :date, 'PENDING', 0)
                        ON CONFLICT (tenant_id, target_date) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param("date", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public List<PendingRefundReconcileRow> findPendingRefundReconciles(Instant now) {
        return jdbc.sql("""
                        SELECT tenant_id, target_date, filled_count
                        FROM refund_reconcile
                        WHERE status = 'PENDING'
                          AND (retry_at IS NULL OR retry_at <= :now)
                        ORDER BY target_date ASC, tenant_id ASC
                        """)
                .param("now", Timestamp.from(now))
                .query(PaymentHoldRepositoryImpl::mapPendingReconcile)
                .list();
    }

    @Override
    public void scheduleRefundReconcileRetry(String tenantId, LocalDate targetDate, int filledDelta, Instant retryAt) {
        jdbc.sql("""
                        UPDATE refund_reconcile
                        SET filled_count = filled_count + :filled,
                            retry_at = :retryAt
                        WHERE tenant_id = :tid
                          AND target_date = :date
                          AND status = 'PENDING'
                        """)
                .param("filled", filledDelta)
                .param("retryAt", Timestamp.from(retryAt))
                .param("tid", tenantId)
                .param("date", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public Optional<Instant> markRefundReconcileDelayAlertedIfDue(
            String tenantId, LocalDate targetDate, Instant createdAtCutoff, Instant alertedAt) {
        return jdbc.sql("""
                        UPDATE refund_reconcile
                        SET delay_alerted_at = :alertedAt
                        WHERE tenant_id = :tid
                          AND target_date = :date
                          AND status = 'PENDING'
                          AND delay_alerted_at IS NULL
                          AND created_at <= :cutoff
                        RETURNING created_at
                        """)
                .param("alertedAt", Timestamp.from(alertedAt))
                .param("tid", tenantId)
                .param("date", Date.valueOf(targetDate))
                .param("cutoff", Timestamp.from(createdAtCutoff))
                .query((rs, rowNum) -> rs.getTimestamp("created_at").toInstant())
                .optional();
    }

    @Override
    public void markRefundReconcileDone(
            String tenantId,
            LocalDate targetDate,
            int paymentCount,
            long paymentSum,
            int localCount,
            long localSum,
            int filledCount,
            Instant completedAt) {
        jdbc.sql("""
                        UPDATE refund_reconcile
                        SET status = 'DONE',
                            payment_count = :pCount,
                            payment_sum = :pSum,
                            local_count = :lCount,
                            local_sum = :lSum,
                            filled_count = filled_count + :filled,
                            retry_at = NULL,
                            alerted_at = NULL,
                            completed_at = :completedAt
                        WHERE tenant_id = :tid
                          AND target_date = :date
                          AND status = 'PENDING'
                        """)
                .param("pCount", paymentCount)
                .param("pSum", paymentSum)
                .param("lCount", localCount)
                .param("lSum", localSum)
                .param("filled", filledCount)
                .param("completedAt", Timestamp.from(completedAt))
                .param("tid", tenantId)
                .param("date", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public boolean markRefundReconcileMismatchIfPending(
            String tenantId,
            LocalDate targetDate,
            int paymentCount,
            long paymentSum,
            int localCount,
            long localSum,
            int filledCount,
            Instant alertedAt) {
        int updated = jdbc.sql("""
                        UPDATE refund_reconcile
                        SET status = 'MISMATCH',
                            payment_count = :pCount,
                            payment_sum = :pSum,
                            local_count = :lCount,
                            local_sum = :lSum,
                            filled_count = filled_count + :filled,
                            retry_at = NULL,
                            alerted_at = :alertedAt,
                            completed_at = NULL
                        WHERE tenant_id = :tid
                          AND target_date = :date
                          AND status = 'PENDING'
                        """)
                .param("pCount", paymentCount)
                .param("pSum", paymentSum)
                .param("lCount", localCount)
                .param("lSum", localSum)
                .param("filled", filledCount)
                .param("alertedAt", Timestamp.from(alertedAt))
                .param("tid", tenantId)
                .param("date", Date.valueOf(targetDate))
                .update();
        return updated == 1;
    }

    private record MigrationShareRow(String migrationId, String tenantId, int currentPoints) {}

    private static MileageAccountRow mapAccount(ResultSet rs, int rowNum) throws SQLException {
        return new MileageAccountRow(
                rs.getString("user_id"),
                rs.getLong("earned_balance"),
                rs.getLong("migrated_balance"),
                rs.getLong("held_earned"),
                rs.getLong("held_migrated"),
                rs.getBoolean("is_withdrawn"));
    }

    private static PaymentMileageRow mapPaymentMileage(ResultSet rs, int rowNum) throws SQLException {
        long finalSeqRaw = rs.getLong("final_seq");
        Long finalSeq = rs.wasNull() ? null : finalSeqRaw;
        return new PaymentMileageRow(
                rs.getString("payment_id"),
                rs.getString("user_id"),
                rs.getString("tenant_id"),
                rs.getLong("latest_seq"),
                rs.getBoolean("is_closed"),
                rs.getString("pay_result"),
                finalSeq);
    }

    private static PaymentHoldRow mapHold(ResultSet rs, int rowNum) throws SQLException {
        Timestamp heldTs = rs.getTimestamp("held_at");
        return new PaymentHoldRow(
                rs.getString("payment_id"),
                rs.getLong("request_seq"),
                rs.getString("user_id"),
                rs.getString("tenant_id"),
                rs.getInt("amount"),
                rs.getInt("migrated_amount"),
                rs.getInt("earned_amount"),
                rs.getString("status"),
                rs.getString("reject_reason"),
                rs.getString("close_cause"),
                heldTs == null ? null : heldTs.toInstant(),
                rs.getInt("check_count"));
    }

    private static DueHoldRow mapDueHold(ResultSet rs, int rowNum) throws SQLException {
        return new DueHoldRow(
                rs.getString("payment_id"),
                rs.getLong("request_seq"),
                rs.getString("user_id"),
                rs.getString("tenant_id"),
                rs.getInt("check_count"));
    }

    private static UseBreakdown mapUseBreakdown(ResultSet rs, int rowNum) throws SQLException {
        return new UseBreakdown(rs.getInt("earned_used"), rs.getInt("migrated_used"));
    }

    private static MigrationShareRow mapMigrationShare(ResultSet rs, int rowNum) throws SQLException {
        return new MigrationShareRow(
                rs.getString("migration_id"), rs.getString("tenant_id"), rs.getInt("current_points"));
    }

    private static LocalRefundSummary mapLocalRefundSummary(ResultSet rs, int rowNum) throws SQLException {
        return new LocalRefundSummary(rs.getInt("refund_count"), rs.getLong("restore_sum"));
    }

    private static PendingRefundReconcileRow mapPendingReconcile(ResultSet rs, int rowNum) throws SQLException {
        return new PendingRefundReconcileRow(
                rs.getString("tenant_id"), rs.getDate("target_date").toLocalDate(), rs.getInt("filled_count"));
    }
}
