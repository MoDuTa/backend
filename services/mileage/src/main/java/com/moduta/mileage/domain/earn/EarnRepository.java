package com.moduta.mileage.domain.earn;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-03·04·06 대여 적립(rental_earn), 회원 계정(mileage_account), 마일리지 원장(mileage_ledger) 저장소. */
public interface EarnRepository {

    boolean insertRentalEarnIfAbsent(RentalEarnInsert row);

    Optional<RentalEarnRow> lockRentalEarn(String rentalId);

    void fillLateFirstMetadata(
            String rentalId, Instant firstReceivedAt, LocalDate firstRecordDate, String firstEndReason);

    void applyCorrectionMetadata(
            String rentalId,
            Instant correctionReceivedAt,
            LocalDate correctionRecordDate,
            String endReason,
            boolean lateReturn,
            @Nullable Instant returnedAt,
            @Nullable String returnStationId);

    /** 재판정 대상이 아닌 정정 재전송(이미 적립됨·원래 RETURNED 등)도 F-MIL-12 대조 건수용 수신 시각·기록 날짜만 채운다. */
    void fillCorrectionReceivedOnly(String rentalId, Instant correctionReceivedAt, LocalDate correctionRecordDate);

    /** F-MIL-12 대조 시 자정 경계 등으로 어긋난 최초 기록 날짜를 rental 기준 날짜로 맞춘다. */
    void alignFirstRecordDate(String rentalId, LocalDate firstRecordDate);

    /** F-MIL-12 대조 시 자정 경계 등으로 어긋난 정정 기록 날짜를 rental 기준 날짜로 맞춘다. */
    void alignCorrectionRecordDate(String rentalId, LocalDate correctionRecordDate);

    void markWaiting(String rentalId, boolean waitingBudget, boolean waitingHistory);

    void markDone(RentalEarnDoneUpdate update);

    List<String> findWaitingBudgetRentalIds(String tenantId);

    List<String> findWaitingHistoryRentalIds(String tenantId);

    List<String> findTenantsWithWaitingBudget();

    MileageAccountRow lockOrCreateAccount(String userId);

    Optional<MileageAccountRow> findAccount(String userId);

    void addEarnedBalance(String userId, long delta);

    int sumDailyEarned(String userId, LocalDate limitDate);

    int sumMonthlyEarned(String userId, LocalDate firstDayOfMonth, LocalDate nextMonthFirstDay);

    boolean insertEarnLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int amount,
            Instant occurredAt,
            String rentalId,
            EarnSide earnSide,
            String stationId,
            LocalDate limitDate);

    /** F-MIL-12 적용 이력 복구 보완 적립 원장 저장(uq_ledger_recheck). */
    boolean insertRecheckEarnLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int amount,
            Instant occurredAt,
            String rentalId,
            EarnSide earnSide,
            String stationId,
            LocalDate limitDate,
            long recheckAppliedNo);

    /** F-MIL-12 보완 적립 결과를 rental_earn 한쪽에 반영한다(potential_amount 미변경). */
    void applySupplementToRentalEarn(
            String rentalId, EarnSide earnSide, long appliedNo, int rejudgedAmount, int newPaid);

    /** F-MIL-12 보완 적립으로 최초 1P 이상 지급돼 EV-MIL-02를 발행했을 때 is_notified=true로 표시한다. */
    void markNotified(String rentalId);

    List<LedgerEntryRow> findMyLedgerEntries(
            String userId,
            @Nullable Instant fromInclusive,
            @Nullable Instant toExclusive,
            @Nullable LedgerEntryType entryType,
            @Nullable Instant cursorOccurredAt,
            @Nullable String cursorEntryId,
            int limit);

    List<RentalEarnSummaryRow> findRentalEarns(String userId, String rentalId);

    List<TenantPolicyEffectRow> summarizeByTenant(
            Instant fromInclusive, Instant toExclusive, @Nullable String tenantId);

    record RentalEarnInsert(
            String rentalId,
            String tenantId,
            String userId,
            Instant receivedAt,
            String source,
            @Nullable Instant firstReceivedAt,
            @Nullable LocalDate firstRecordDate,
            @Nullable String firstEndReason,
            @Nullable Instant correctionReceivedAt,
            @Nullable LocalDate correctionRecordDate,
            String endReason,
            boolean lateReturn,
            Instant rideStartedAt,
            String rentStationId,
            @Nullable Instant returnedAt,
            @Nullable String returnStationId,
            @Nullable Instant dueAt) {}

    record RentalEarnRow(
            String rentalId,
            String tenantId,
            String userId,
            String status,
            boolean waitingBudget,
            boolean waitingHistory,
            Instant receivedAt,
            @Nullable Instant firstReceivedAt,
            @Nullable LocalDate firstRecordDate,
            @Nullable Instant correctionReceivedAt,
            @Nullable LocalDate correctionRecordDate,
            boolean correctionApplied,
            String endReason,
            boolean lateReturn,
            Instant rideStartedAt,
            String rentStationId,
            @Nullable Instant returnedAt,
            @Nullable String returnStationId,
            @Nullable String skipReason,
            @Nullable Long rentAppliedNo,
            @Nullable Integer rentAiAmount,
            @Nullable Integer rentPaid,
            @Nullable String rentZeroReason,
            @Nullable Long returnAppliedNo,
            @Nullable Integer returnAiAmount,
            @Nullable Integer returnPaid,
            @Nullable String returnZeroReason,
            boolean notified) {}

    record RentalEarnDoneUpdate(
            String rentalId,
            boolean correctionApplied,
            @Nullable String skipReason,
            @Nullable Long rentAppliedNo,
            @Nullable Long rentTargetSeq,
            @Nullable Integer rentAiAmount,
            int rentPaid,
            @Nullable String rentZeroReason,
            @Nullable Long returnAppliedNo,
            @Nullable Long returnTargetSeq,
            @Nullable Integer returnAiAmount,
            int returnPaid,
            @Nullable String returnZeroReason,
            @Nullable Integer potentialAmount,
            @Nullable LocalDate potentialMonth,
            boolean notified,
            Instant processedAt) {}

    record MileageAccountRow(
            String userId,
            long earnedBalance,
            long migratedBalance,
            long heldEarned,
            long heldMigrated,
            boolean withdrawn) {

        public long totalBalance() {
            return earnedBalance + migratedBalance;
        }

        public long heldAmount() {
            return heldEarned + heldMigrated;
        }

        public long availableBalance() {
            return totalBalance() - heldAmount();
        }
    }

    record LedgerEntryRow(
            String entryId,
            LedgerEntryType entryType,
            int amount,
            Instant occurredAt,
            @Nullable String tenantId,
            @Nullable String stationId,
            @Nullable EarnSide earnSide,
            @Nullable String rentalId,
            @Nullable String paymentId,
            @Nullable String migrationId,
            @Nullable String adjustmentId) {}

    record RentalEarnSummaryRow(EarnSide earnSide, int amount, String stationId, Instant occurredAt) {}

    record TenantPolicyEffectRow(
            String tenantId, long paidTotal, long usedTotal, int rentEarnCount, int returnEarnCount) {}
}
