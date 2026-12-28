package com.moduta.mileage.application.budget;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_PERIOD_INVALID;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult.AnnualSection;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult.MigrationTotalSection;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult.MonthSection;
import com.moduta.mileage.application.budget.dto.BudgetOverviewResult.TenantSection;
import com.moduta.mileage.domain.budget.AnnualBudget;
import com.moduta.mileage.domain.budget.AnnualBudgetRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.BudgetSnapshot;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.MigrationTenantTotalRow;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.TenantMonthUsageRow;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanTenant;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-MIL-02 마일리지 총예산·지자체 월 예산 집행 현황 조회(API-MIL-03). */
@Service
@RequiredArgsConstructor
public class GetBudgetOverview {

    private final AnnualBudgetRepository annualBudgetRepository;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BudgetOverviewResult execute(
            CurrentUser actor,
            @Nullable String fromMonthRaw,
            @Nullable String toMonthRaw,
            @Nullable String tenantIdRaw) {
        if (actor.role() != UserRole.CENTRAL_MASTER && actor.role() != UserRole.CENTRAL_GENERAL) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        LocalDate fromMonth = BudgetParsingSupport.parseYearMonth(fromMonthRaw, MIL_PERIOD_INVALID);
        LocalDate toMonth = BudgetParsingSupport.parseYearMonth(toMonthRaw, MIL_PERIOD_INVALID);
        if (fromMonth.isAfter(toMonth) || fromMonth.getYear() != toMonth.getYear()) {
            throw new BusinessException(MIL_PERIOD_INVALID);
        }
        String tenantFilter = BudgetParsingSupport.normalizeOptionalTenantId(tenantIdRaw);

        Instant now = databaseTime.now();
        LocalDate currentMonth = BudgetParsingSupport.currentKstMonth(now);
        int fiscalYear = fromMonth.getYear();

        Optional<AnnualBudget> annualOpt = annualBudgetRepository.findById(fiscalYear);
        Long totalBudget = annualOpt.map(AnnualBudget::getTotalBudget).orElse(null);
        long expiredEarnedTotal =
                annualOpt.map(AnnualBudget::getExpiredEarnedTotal).orElse(0L);
        Instant registeredAt = annualOpt.map(AnnualBudget::getRegisteredAt).orElse(null);
        Instant changedAt = annualOpt.map(AnnualBudget::getChangedAt).orElse(null);

        Long remainingBudget = null;
        Long unallocatedRemaining = null;
        if (totalBudget != null) {
            if (fiscalYear == currentMonth.getYear()) {
                BudgetSnapshot snapshot = budgetLedgerRepository.readBudgetSnapshot(fiscalYear, currentMonth);
                remainingBudget = totalBudget - snapshot.yearPaidTotal() + expiredEarnedTotal;
                unallocatedRemaining =
                        remainingBudget - snapshot.currentMonthRemaining() - snapshot.unsavedPlannedAmount();
            } else {
                long yearPaid = budgetLedgerRepository.sumPaidTotalByFiscalYear(fiscalYear);
                remainingBudget = totalBudget - yearPaid + expiredEarnedTotal;
            }
        }

        // 전국 월 합계는 tenantId 필터와 무관하게 정확히 계산하기 위해 전체 지자체 행을 읽은 뒤 tenants[]만 필터링한다.
        Map<LocalDate, MonthPlan> plansByMonth = new HashMap<>();
        for (MonthPlan plan : budgetLedgerRepository.findMonthPlansInRange(fromMonth, toMonth)) {
            plansByMonth.put(plan.getTargetMonth(), plan);
        }

        Map<LocalDate, Map<String, MonthPlanTenant>> planTenantsByMonth = new HashMap<>();
        for (MonthPlanTenant pt : budgetLedgerRepository.findPlanTenantsInRange(fromMonth, toMonth, null)) {
            planTenantsByMonth
                    .computeIfAbsent(pt.targetMonth(), ignored -> new HashMap<>())
                    .put(pt.tenantId(), pt);
        }

        Map<LocalDate, Map<String, TenantMonthBudget>> budgetsByMonth = new HashMap<>();
        for (TenantMonthBudget b : budgetLedgerRepository.findMonthBudgetsInRange(fromMonth, toMonth, null)) {
            budgetsByMonth
                    .computeIfAbsent(b.targetMonth(), ignored -> new HashMap<>())
                    .put(b.tenantId(), b);
        }

        Map<LocalDate, Map<String, Long>> usagesByMonth = new HashMap<>();
        for (TenantMonthUsageRow u : budgetLedgerRepository.findMonthUsagesInRange(fromMonth, toMonth, null)) {
            usagesByMonth
                    .computeIfAbsent(u.targetMonth(), ignored -> new HashMap<>())
                    .put(u.tenantId(), u.usedTotal());
        }

        List<MonthSection> months = new ArrayList<>();
        for (LocalDate m = fromMonth; !m.isAfter(toMonth); m = m.plusMonths(1)) {
            MonthPlan plan = plansByMonth.get(m);
            Map<String, MonthPlanTenant> planTenants = planTenantsByMonth.getOrDefault(m, Map.of());
            Map<String, TenantMonthBudget> budgets = budgetsByMonth.getOrDefault(m, Map.of());
            Map<String, Long> usages = usagesByMonth.getOrDefault(m, Map.of());

            Set<String> allTenants = new TreeSet<>();
            allTenants.addAll(planTenants.keySet());
            allTenants.addAll(budgets.keySet());
            allTenants.addAll(usages.keySet());

            long monthAllocated = 0L;
            long monthPaid = 0L;
            long monthUsed = 0L;
            long monthPotential = 0L;
            List<TenantSection> tenantSections = new ArrayList<>();

            for (String tid : allTenants) {
                TenantMonthBudget budget = budgets.get(tid);
                MonthPlanTenant planTenant = planTenants.get(tid);
                long usedTotal = usages.getOrDefault(tid, 0L);

                if (budget != null) {
                    monthAllocated += budget.getAllocated();
                    monthPaid += budget.getPaidTotal();
                    monthPotential += budget.getPotentialTotal();
                }
                monthUsed += usedTotal;

                if (tenantFilter != null && !tenantFilter.equals(tid)) {
                    continue;
                }
                Long allocated = budget == null ? null : budget.getAllocated();
                long paidTotal = budget == null ? 0L : budget.getPaidTotal();
                long potentialTotal = budget == null ? 0L : budget.getPotentialTotal();
                Double exhaustionRate = calculateExhaustionRate(allocated, paidTotal);

                tenantSections.add(TenantSection.builder()
                        .tenantId(tid)
                        .allocated(allocated)
                        .allocType(budget == null ? null : budget.getAllocType().name())
                        .plannedAmount(planTenant == null ? null : planTenant.getPlannedAmount())
                        .paidTotal(paidTotal)
                        .usedTotal(usedTotal)
                        .potentialTotal(potentialTotal)
                        .exhaustionRate(exhaustionRate)
                        .status(budget == null ? null : budget.getStatus().name())
                        .exhaustedAt(budget == null ? null : budget.getExhaustedAt())
                        .build());
            }

            months.add(MonthSection.builder()
                    .targetMonth(BudgetParsingSupport.formatMonth(m))
                    .planStatus(plan == null ? null : plan.getPlanStatus().name())
                    .nationalLimit(plan == null ? null : plan.getNationalLimit())
                    .allocated(monthAllocated)
                    .paidTotal(monthPaid)
                    .usedTotal(monthUsed)
                    .potentialTotal(monthPotential)
                    .tenants(tenantSections)
                    .build());
        }

        List<MigrationTotalSection> migrationTotals = new ArrayList<>();
        for (MigrationTenantTotalRow row : budgetLedgerRepository.findMigrationTotals(tenantFilter)) {
            migrationTotals.add(MigrationTotalSection.builder()
                    .tenantId(row.tenantId())
                    .migratedTotal(row.migratedTotal())
                    .expiredTotal(row.expiredTotal())
                    .build());
        }

        return BudgetOverviewResult.builder()
                .annual(AnnualSection.builder()
                        .fiscalYear(fiscalYear)
                        .totalBudget(totalBudget)
                        .remainingBudget(remainingBudget)
                        .unallocatedRemaining(unallocatedRemaining)
                        .expiredEarnedTotal(expiredEarnedTotal)
                        .registeredAt(registeredAt)
                        .changedAt(changedAt)
                        .build())
                .months(months)
                .migrationTotals(migrationTotals)
                .build();
    }

    private static @Nullable Double calculateExhaustionRate(@Nullable Long allocated, long paidTotal) {
        if (allocated == null || allocated <= 0L) {
            return null;
        }
        return BigDecimal.valueOf(paidTotal)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(allocated), 1, RoundingMode.HALF_UP)
                .doubleValue();
    }
}
