package com.moduta.mileage.application.budget;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.budget.MonthlyAllocationCalculator.PlannedTenantAllocation;
import com.moduta.mileage.domain.budget.AnnualBudget;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.MonthPlanTenant;
import com.moduta.mileage.domain.budget.MonthPlanTenantRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-10 지자체 월 예산 자동 배정.
 *
 * <p>매월 1일 00:00 KST 스케줄과 1분 주기 빠진 곳 채우기 스케줄이 공통으로 호출한다.
 * 계획은 그달 한 번만 생성하고, 지자체별 월 예산 저장은 지자체마다 독립 트랜잭션으로 수행한다.
 */
@Service
@RequiredArgsConstructor
public class RunMonthlyBudgetAllocation {

    private final TransactionTemplate transactionTemplate;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final MonthPlanRepository monthPlanRepository;
    private final MonthPlanTenantRepository monthPlanTenantRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final Outbox outbox;
    private final DatabaseTime databaseTime;
    private final SavePlannedTenantBudgets savePlannedTenantBudgets;

    /** 당월 자동 배정 계획 생성(미생성 시)과 미저장 지자체 저장을 실행하고, 이번에 새로 저장한 지자체 수를 돌려준다. */
    public int execute() {
        LocalDate targetMonth = BudgetParsingSupport.currentKstMonth(databaseTime.now());
        return executeForMonth(targetMonth);
    }

    int executeForMonth(LocalDate targetMonth) {
        Boolean shouldSaveTenants = transactionTemplate.execute(status -> ensureMonthPlan(targetMonth));
        if (!Boolean.TRUE.equals(shouldSaveTenants)) {
            return 0;
        }
        return savePlannedTenantBudgets.saveAllUnsaved(targetMonth);
    }

    private boolean ensureMonthPlan(LocalDate targetMonth) {
        Instant now = databaseTime.now();
        int fiscalYear = targetMonth.getYear();
        AnnualBudget annual = budgetLedgerRepository.lockOrCreateAnnualBudget(fiscalYear);

        Optional<MonthPlan> existingPlan = monthPlanRepository.findById(targetMonth);
        if (existingPlan.isPresent()) {
            return existingPlan.get().getPlanStatus() == PlanStatus.PLANNED;
        }

        Long totalBudget = annual.getTotalBudget();
        if (totalBudget == null) {
            // F-MIL-10 E1: 총예산 미등록 → NO_BUDGET 1회 기록 + EV-MIL-02·EV-COM-01 각 1회 발행
            if (budgetLedgerRepository.insertNoBudgetMonthPlanIfAbsent(targetMonth, now)) {
                MileageAlertEvents.publishAllocationFailed(outbox, targetMonth, now);
                MileageAlertEvents.publishNoAnnualBudgetOpsAlert(outbox, targetMonth, now);
            }
            return false;
        }

        long yearPaid = budgetLedgerRepository.sumPaidTotalByFiscalYear(fiscalYear);
        long remainingBudget = Math.max(0L, totalBudget - yearPaid + annual.getExpiredEarnedTotal());
        int remainingMonths = 13 - targetMonth.getMonthValue();
        long nationalLimit = remainingBudget / remainingMonths;

        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        monthPlanRepository.saveAndFlush(MonthPlan.planned(
                targetMonth, remainingBudget, remainingMonths, nationalLimit, latestRule.getRuleId(), now));

        Instant monthStart =
                targetMonth.atStartOfDay().atOffset(BudgetParsingSupport.KST).toInstant();
        List<PlannedTenantAllocation> allocations = MonthlyAllocationCalculator.calculate(
                nationalLimit,
                budgetLedgerRepository.findActiveTenantsWithStationCount(monthStart),
                budgetLedgerRepository.findPreviousMonthPlannedPotentials(targetMonth.minusMonths(1)));

        for (PlannedTenantAllocation item : allocations) {
            monthPlanTenantRepository.saveAndFlush(MonthPlanTenant.create(
                    targetMonth,
                    item.tenantId(),
                    item.plannedAmount(),
                    item.stationCount(),
                    item.potentialBasis(),
                    item.estimated()));
        }
        return true;
    }
}
