package com.moduta.mileage.domain.payment;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-07·08·11 결제 마일리지 보류·확정·복구·환불 대조 저장소. */
public interface PaymentHoldRepository {

    MileageAccountRow lockOrCreateAccount(String userId);

    boolean insertPaymentMileageIfAbsent(String paymentId, String userId, String tenantId, long latestSeq);

    Optional<PaymentMileageRow> lockPaymentMileage(String paymentId);

    boolean advanceLatestSeqIfOpen(String paymentId, long newSeq);

    boolean closePaymentIfOpen(
            String paymentId,
            String payResult,
            @Nullable Long finalSeq,
            String closedBy,
            Instant closedAt,
            long minLatestSeq);

    Optional<PaymentHoldRow> findHold(String paymentId, long requestSeq);

    Optional<PaymentHoldRow> findActiveHold(String paymentId);

    void insertHeld(
            String paymentId,
            long requestSeq,
            String userId,
            String tenantId,
            int amount,
            int migratedAmount,
            int earnedAmount,
            Instant heldAt,
            Instant nextCheckAt);

    void insertRejected(
            String paymentId, long requestSeq, String userId, String tenantId, int amount, String rejectReason);

    void confirmHold(String paymentId, long requestSeq, Instant closedAt);

    void releaseHold(String paymentId, long requestSeq, String closeCause, Instant closedAt);

    void bumpNextCheck(String paymentId, long requestSeq, int expectedCheckCount, Instant nextCheckAt);

    /** F-MIL-08: 보류 중이며 next_check_at <= now인 건을 지자체별 라운드로빈으로 최대 limit건 조회한다. */
    List<DueHoldRow> findDueHeldPaymentsRoundRobin(Instant now, int limit);

    void addHoldToAccount(String userId, int earnedDelta, int migratedDelta);

    void confirmHoldDeduction(String userId, int earnedAmount, int migratedAmount);

    void releaseHoldOnly(String userId, int earnedAmount, int migratedAmount);

    void expireHeldForWithdrawn(String userId, int earnedAmount, int migratedAmount);

    void addRefundRestoreToAccount(String userId, int earnedDelta, int migratedDelta);

    boolean insertUseLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId);

    Optional<UseBreakdown> findUseBreakdown(String paymentId);

    int sumRestoredEarnedByPayment(String paymentId);

    Optional<Integer> findRefundLedgerAbsAmount(String refundReasonId);

    boolean insertRefundRestoreLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedDelta,
            int migratedDelta,
            Instant occurredAt,
            String paymentId,
            String refundReasonId,
            Instant refundCompletedAt);

    boolean insertHoldExpireLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId);

    boolean insertRefundExpireLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int totalAmount,
            int earnedAmount,
            int migratedAmount,
            Instant occurredAt,
            String paymentId,
            String refundReasonId,
            Instant refundCompletedAt);

    void addTenantMonthUsage(LocalDate targetMonth, String tenantId, long delta);

    void addAnnualExpiredEarned(int fiscalYear, long delta);

    /** D-MIL-43: 탈퇴 회원의 이관분 소멸액을 지자체별 current_points 비율로 나눠 migration_tenant_total.expired_total에 반영한다. */
    void distributeWithdrawnMigratedExpiration(String userId, long migratedExpiredAmount);

    LocalRefundSummary summarizeLocalRefunds(String tenantId, Instant fromInclusive, Instant toExclusive);

    Optional<LocalDate> findMaxRefundReconcileDate(String tenantId);

    void upsertRefundReconcilePendingIfAbsent(String tenantId, LocalDate targetDate);

    List<PendingRefundReconcileRow> findPendingRefundReconciles(Instant now);

    void scheduleRefundReconcileRetry(String tenantId, LocalDate targetDate, int filledDelta, Instant retryAt);

    Optional<Instant> markRefundReconcileDelayAlertedIfDue(
            String tenantId, LocalDate targetDate, Instant createdAtCutoff, Instant alertedAt);

    void markRefundReconcileDone(
            String tenantId,
            LocalDate targetDate,
            int paymentCount,
            long paymentSum,
            int localCount,
            long localSum,
            int filledCount,
            Instant completedAt);

    /** PENDING 상태일 때만 MISMATCH로 전환한다. 이번에 새로 전환됐으면 true. */
    boolean markRefundReconcileMismatchIfPending(
            String tenantId,
            LocalDate targetDate,
            int paymentCount,
            long paymentSum,
            int localCount,
            long localSum,
            int filledCount,
            Instant alertedAt);

    record MileageAccountRow(
            String userId,
            long earnedBalance,
            long migratedBalance,
            long heldEarned,
            long heldMigrated,
            boolean withdrawn) {

        public long earnedAvailable() {
            return earnedBalance - heldEarned;
        }

        public long migratedAvailable() {
            return migratedBalance - heldMigrated;
        }

        public long availableBalance() {
            return earnedAvailable() + migratedAvailable();
        }
    }

    record PaymentMileageRow(
            String paymentId,
            String userId,
            String tenantId,
            long latestSeq,
            boolean closed,
            @Nullable String payResult,
            @Nullable Long finalSeq) {}

    record PaymentHoldRow(
            String paymentId,
            long requestSeq,
            String userId,
            String tenantId,
            int amount,
            int migratedAmount,
            int earnedAmount,
            String status,
            @Nullable String rejectReason,
            @Nullable String closeCause,
            @Nullable Instant heldAt,
            int checkCount) {}

    record DueHoldRow(String paymentId, long requestSeq, String userId, String tenantId, int checkCount) {}

    record UseBreakdown(int earnedUsed, int migratedUsed) {}

    record LocalRefundSummary(int refundCount, long restoreSum) {}

    record PendingRefundReconcileRow(String tenantId, LocalDate targetDate, int filledCount) {}
}
