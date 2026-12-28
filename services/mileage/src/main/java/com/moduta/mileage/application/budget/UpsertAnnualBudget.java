package com.moduta.mileage.application.budget;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_BUDGET_CHANGED;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_FISCAL_YEAR_INVALID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_UNALLOCATED_EXCEEDED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.application.budget.MonthlyAllocationCalculator.PlannedTenantAllocation;
import com.moduta.mileage.application.budget.dto.UpsertAnnualBudgetCommand;
import com.moduta.mileage.application.budget.dto.UpsertAnnualBudgetResult;
import com.moduta.mileage.domain.budget.AnnualBudget;
import com.moduta.mileage.domain.budget.AnnualBudgetRepository;
import com.moduta.mileage.domain.budget.BudgetChange;
import com.moduta.mileage.domain.budget.BudgetChangeRepository;
import com.moduta.mileage.domain.budget.BudgetChangeType;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.BudgetSnapshot;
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
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-MIL-02 A4 회계연도 총예산 등록·변경(API-MIL-05). 미등록으로 빠진 당월은 즉시 F-MIL-10 배정을 시작한다. */
@Service
@RequiredArgsConstructor
public class UpsertAnnualBudget {

    private final TransactionTemplate transactionTemplate;
    private final AnnualBudgetRepository annualBudgetRepository;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final BudgetChangeRepository budgetChangeRepository;
    private final MonthPlanRepository monthPlanRepository;
    private final MonthPlanTenantRepository monthPlanTenantRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final DatabaseTime databaseTime;
    private final SavePlannedTenantBudgets savePlannedTenantBudgets;

    public UpsertAnnualBudgetResult execute(CurrentUser actor, UpsertAnnualBudgetCommand command) {
        if (actor.role() != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        if (command.getFiscalYear() == null) {
            throw new BusinessException(MIL_INVALID_REQUEST, "회계연도를 입력해 주세요.");
        }
        int fiscalYear = command.getFiscalYear();
        long newTotalBudget = BudgetParsingSupport.parseRequiredNonNegativeLong(command.getTotalBudget());
        Long expectedTotalBudget = BudgetParsingSupport.parseOptionalNonNegativeLong(command.getExpectedTotalBudget());
        String changeReason = BudgetParsingSupport.normalizeChangeReason(command.getChangeReason());

        TxOutcome outcome = transactionTemplate.execute(status ->
                executeInTransaction(actor.userId(), fiscalYear, newTotalBudget, expectedTotalBudget, changeReason));
        if (outcome == null) {
            throw new IllegalStateException("총예산 저장 트랜잭션 결과가 비어 있습니다.");
        }

        // 미등록으로 빠진 당월 계획이 새로 생성되었으면 지자체별 독립 트랜잭션으로 저장을 이어서 수행한다.
        if (outcome.result().isAllocationStarted() && outcome.allocationMonth() != null) {
            savePlannedTenantBudgets.saveAllUnsaved(outcome.allocationMonth());
        }
        return outcome.result();
    }

    private TxOutcome executeInTransaction(
            String actorId,
            int fiscalYear,
            long newTotalBudget,
            @Nullable Long expectedTotalBudget,
            @Nullable String changeReason) {
        if (fiscalYear < 2000 || fiscalYear > 2999) {
            throw new BusinessException(MIL_FISCAL_YEAR_INVALID);
        }

        // 잠금을 획득한 뒤 DB 기준 시각을 읽어 연말·새해 경계 경합을 방지한다.
        AnnualBudget annual = budgetLedgerRepository.lockOrCreateAnnualBudget(fiscalYear);
        Instant now = databaseTime.now();
        LocalDate currentMonth = BudgetParsingSupport.currentKstMonth(now);
        int currentYear = currentMonth.getYear();
        if (fiscalYear < currentYear) {
            throw new BusinessException(MIL_FISCAL_YEAR_INVALID);
        }
        Long currentTotalBudget = annual.getTotalBudget();
        if (!Objects.equals(expectedTotalBudget, currentTotalBudget)) {
            throw new BusinessException(MIL_BUDGET_CHANGED);
        }

        long newRemainingBudget;
        Long unallocatedRemaining = null;
        if (fiscalYear == currentYear) {
            BudgetSnapshot snapshot = budgetLedgerRepository.readBudgetSnapshot(fiscalYear, currentMonth);
            newRemainingBudget = newTotalBudget - snapshot.yearPaidTotal() + annual.getExpiredEarnedTotal();
            long newUnallocated =
                    newRemainingBudget - snapshot.currentMonthRemaining() - snapshot.unsavedPlannedAmount();
            if (newUnallocated < 0L) {
                long currentUnallocated = currentTotalBudget == null
                        ? 0L
                        : (currentTotalBudget - snapshot.yearPaidTotal() + annual.getExpiredEarnedTotal())
                                - snapshot.currentMonthRemaining()
                                - snapshot.unsavedPlannedAmount();
                throw new BusinessException(MIL_UNALLOCATED_EXCEEDED, "미배정 남은 예산(" + currentUnallocated + "P)을 넘습니다.");
            }
            unallocatedRemaining = newUnallocated;
        } else {
            long yearPaid = budgetLedgerRepository.sumPaidTotalByFiscalYear(fiscalYear);
            newRemainingBudget = newTotalBudget - yearPaid + annual.getExpiredEarnedTotal();
            if (newRemainingBudget < 0L) {
                throw new BusinessException(MIL_UNALLOCATED_EXCEEDED, "미배정 남은 예산(0P)을 넘습니다.");
            }
        }

        BudgetChangeType changeType;
        if (currentTotalBudget == null) {
            changeType = BudgetChangeType.REGISTER;
            annual.register(newTotalBudget, now);
            budgetChangeRepository.saveAndFlush(
                    BudgetChange.annualRegister(fiscalYear, newTotalBudget, changeReason, actorId, now));
        } else {
            changeType = BudgetChangeType.CHANGE;
            annual.change(newTotalBudget, now);
            budgetChangeRepository.saveAndFlush(BudgetChange.annualChange(
                    fiscalYear, currentTotalBudget, newTotalBudget, changeReason, actorId, now));
        }
        annualBudgetRepository.saveAndFlush(annual);

        // 미등록으로 빠진 당월 배정(NO_BUDGET)이 있으면 같은 트랜잭션에서 PLANNED 계획을 생성한다.
        boolean allocationStarted = false;
        LocalDate allocationMonth = null;
        if (changeType == BudgetChangeType.REGISTER && fiscalYear == currentYear) {
            Optional<MonthPlan> existingPlan = monthPlanRepository.findById(currentMonth);
            if (existingPlan.isPresent() && existingPlan.get().getPlanStatus() == PlanStatus.NO_BUDGET) {
                long newlyPlannedSum =
                        createPlanOverNoBudget(existingPlan.get(), currentMonth, newRemainingBudget, now);
                allocationStarted = true;
                allocationMonth = currentMonth;
                unallocatedRemaining = Objects.requireNonNull(unallocatedRemaining) - newlyPlannedSum;
            }
        }

        UpsertAnnualBudgetResult result = UpsertAnnualBudgetResult.builder()
                .fiscalYear(fiscalYear)
                .totalBudget(newTotalBudget)
                .remainingBudget(newRemainingBudget)
                .unallocatedRemaining(unallocatedRemaining)
                .changeType(changeType.name())
                .allocationStarted(allocationStarted)
                .build();
        return new TxOutcome(result, allocationMonth);
    }

    private long createPlanOverNoBudget(MonthPlan plan, LocalDate targetMonth, long remainingBudget, Instant now) {
        int remainingMonths = 13 - targetMonth.getMonthValue();
        long nationalLimit = remainingBudget / remainingMonths;
        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        plan.transitionToPlanned(remainingBudget, remainingMonths, nationalLimit, latestRule.getRuleId(), now);
        monthPlanRepository.saveAndFlush(plan);

        Instant monthStart =
                targetMonth.atStartOfDay().atOffset(BudgetParsingSupport.KST).toInstant();
        List<PlannedTenantAllocation> allocations = MonthlyAllocationCalculator.calculate(
                nationalLimit,
                budgetLedgerRepository.findActiveTenantsWithStationCount(monthStart),
                budgetLedgerRepository.findPreviousMonthPlannedPotentials(targetMonth.minusMonths(1)));

        long totalPlanned = 0L;
        for (PlannedTenantAllocation item : allocations) {
            monthPlanTenantRepository.saveAndFlush(MonthPlanTenant.create(
                    targetMonth,
                    item.tenantId(),
                    item.plannedAmount(),
                    item.stationCount(),
                    item.potentialBasis(),
                    item.estimated()));
            totalPlanned += item.plannedAmount();
        }
        return totalPlanned;
    }

    private record TxOutcome(
            UpsertAnnualBudgetResult result, @Nullable LocalDate allocationMonth) {}
}
