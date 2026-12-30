package com.moduta.mileage.domain.budget;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-02·10 예산 잠금, 집계, 자동 배정 계획 조회·조건부 갱신 저장소. */
public interface BudgetLedgerRepository {

    AnnualBudget lockOrCreateAnnualBudget(int fiscalYear);

    Optional<TenantMonthBudget> lockTenantMonthBudget(LocalDate targetMonth, String tenantId);

    long sumPaidTotalByFiscalYear(int fiscalYear);

    /** 한 SQL 스냅샷에서 회계연도 지급 합계·당월 남은 예산 합계·당월 미저장 계획 합계를 동시에 읽는다. */
    BudgetSnapshot readBudgetSnapshot(int fiscalYear, LocalDate currentMonth);

    Optional<String> findTenantSnapshotStatus(String tenantId);

    List<ActiveTenantStationCount> findActiveTenantsWithStationCount(Instant asOf);

    List<PreviousMonthPotential> findPreviousMonthPlannedPotentials(LocalDate previousMonth);

    /** NO_BUDGET 계획 행을 1회만 삽입한다. 새로 넣었으면 true. */
    boolean insertNoBudgetMonthPlanIfAbsent(LocalDate targetMonth, Instant now);

    List<UnsavedPlanTenant> findUnsavedPlanTenants(LocalDate targetMonth);

    /** 계획 행을 저장 완료로 표시한다. 아직 저장 전이던 1행을 바꿨으면 true. */
    boolean markPlanTenantSaved(LocalDate targetMonth, String tenantId, Instant now);

    List<MonthPlan> findMonthPlansInRange(LocalDate fromMonth, LocalDate toMonth);

    List<MonthPlanTenant> findPlanTenantsInRange(LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId);

    List<TenantMonthBudget> findMonthBudgetsInRange(LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId);

    List<TenantMonthUsageRow> findMonthUsagesInRange(LocalDate fromMonth, LocalDate toMonth, @Nullable String tenantId);

    List<MigrationTenantTotalRow> findMigrationTotals(@Nullable String tenantId);

    /** D-MIL-49: 전국 이관 미사용 잔액 합계(결제 보류 중인 이관분 포함). */
    long sumMigratedUnusedBalance();

    record BudgetSnapshot(long yearPaidTotal, long currentMonthRemaining, long unsavedPlannedAmount) {}

    record ActiveTenantStationCount(String tenantId, int stationCount) {}

    record PreviousMonthPotential(String tenantId, int stationCount, long potentialTotal) {}

    record UnsavedPlanTenant(String tenantId, long plannedAmount) {}

    record TenantMonthUsageRow(LocalDate targetMonth, String tenantId, long usedTotal) {}

    record MigrationTenantTotalRow(String tenantId, long migratedTotal, long expiredTotal) {}
}
