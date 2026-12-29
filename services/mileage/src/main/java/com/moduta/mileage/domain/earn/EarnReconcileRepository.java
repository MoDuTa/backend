package com.moduta.mileage.domain.earn;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-12 적립 대조(earn_reconcile_tenant, earn_reconcile_day, earn_recheck) 저장소. */
public interface EarnReconcileRepository {

    void insertTenantIfAbsent(String tenantId);

    Optional<EarnReconcileTenantRow> findTenant(String tenantId);

    Optional<EarnReconcileTenantRow> lockTenant(String tenantId);

    List<String> findActiveTenantIds();

    /** ACTIVE/PAUSED/ENDED에 도달한 지자체 중 아직 CLOSED/EXCLUDED가 아닌 대상 지자체 목록. */
    List<String> findEligibleSnapshotTenantIds();

    void recordResponseAndCloseDate(String tenantId, @Nullable LocalDate closeDate);

    /** 하루에 한 번만 no_response_days를 1 올린다(last_no_response_date IS DISTINCT FROM todayKst). */
    void recordNoResponse(String tenantId, LocalDate todayKst);

    boolean markTenantExcluded(String tenantId, Instant closedAt);

    void updateLastDoneDate(String tenantId, @Nullable LocalDate lastDoneDate);

    boolean markTenantClosed(String tenantId, LocalDate lastDoneDate, Instant closedAt);

    void insertDayIfAbsent(String tenantId, LocalDate targetDate);

    List<LocalDate> findPendingDates(String tenantId);

    Optional<LocalDate> findMaxTargetDate(String tenantId);

    Optional<LocalDate> findOldestPendingDate(String tenantId);

    Optional<LocalDate> findMaxDoneDateBefore(String tenantId, LocalDate beforeExclusive);

    Optional<LocalDate> findMaxDoneDate(String tenantId);

    int countPendingDays(String tenantId);

    int countPendingDaysUpTo(String tenantId, LocalDate closeDate);

    boolean existsDoneDay(String tenantId, LocalDate targetDate);

    void updateDayProgress(
            String tenantId,
            LocalDate targetDate,
            @Nullable Integer firstCount,
            @Nullable Integer firstLocalCount,
            @Nullable Integer correctionCount,
            @Nullable Integer correctionLocalCount,
            int filledDelta,
            boolean historyChecked);

    boolean markDayDone(
            String tenantId,
            LocalDate targetDate,
            int firstCount,
            int firstLocalCount,
            int correctionCount,
            int correctionLocalCount,
            int filledDelta,
            Instant completedAt);

    int countFirstByDate(String tenantId, LocalDate date);

    int countCorrectionByDate(String tenantId, LocalDate date);

    boolean existsWaitingHistory(String tenantId);

    /**
     * 복구된 tenant_status_history 기준 applied_no와 rental_earn에 기록된 rent_applied_no/return_applied_no가
     * 다르고 아직 earn_recheck에 기록되지 않은 DONE 대여 번호 목록을 찾는다.
     */
    List<String> findDoneRentalsWithHistoryMismatch(String tenantId);

    boolean insertRecheckIfAbsent(EarnRecheckInsert row);

    boolean existsRecheck(String tenantId, String rentalId, EarnSide earnSide, long appliedNo);

    record EarnReconcileTenantRow(
            String tenantId,
            String status,
            @Nullable LocalDate lastDoneDate,
            @Nullable LocalDate closeDate,
            int noResponseDays,
            @Nullable LocalDate lastNoResponseDate,
            @Nullable Instant closedAt) {}

    record EarnRecheckInsert(
            String tenantId,
            String rentalId,
            EarnSide earnSide,
            long appliedNo,
            String result,
            int paidBefore,
            int rejudgedAmount,
            int supplementAmount,
            @Nullable String entryId,
            @Nullable String anomalyReason,
            Instant checkedAt) {}
}
