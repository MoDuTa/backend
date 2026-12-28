package com.moduta.mileage.application.budget;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_BUDGET_BELOW_PAID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_BUDGET_CHANGED;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_BUDGET_NOT_READY;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_FORBIDDEN;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_TARGET_MONTH_INVALID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_TENANT_ENDED;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_UNALLOCATED_EXCEEDED;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.mileage.application.budget.dto.AdjustTenantMonthBudgetCommand;
import com.moduta.mileage.application.budget.dto.AdjustTenantMonthBudgetResult;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.domain.budget.AllocType;
import com.moduta.mileage.domain.budget.AnnualBudget;
import com.moduta.mileage.domain.budget.BudgetChange;
import com.moduta.mileage.domain.budget.BudgetChangeRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.BudgetSnapshot;
import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.MonthPlanTenant;
import com.moduta.mileage.domain.budget.MonthPlanTenantRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudget.AdjustTransition;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** F-MIL-02 당월 지자체 예산 조정(API-MIL-04). 대여소 대상 일괄 변경은 예산 잠금 밖(커밋 후)에서 실행한다(D-MIL-21). */
@Service
@RequiredArgsConstructor
public class AdjustTenantMonthBudget {

    private static final Logger log = LoggerFactory.getLogger(AdjustTenantMonthBudget.class);

    private final TransactionTemplate transactionTemplate;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final MonthPlanRepository monthPlanRepository;
    private final MonthPlanTenantRepository monthPlanTenantRepository;
    private final TenantMonthBudgetRepository tenantMonthBudgetRepository;
    private final BudgetChangeRepository budgetChangeRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final Outbox outbox;
    private final DatabaseTime databaseTime;
    private final StationTargetRejudgePort stationTargetRejudgePort;

    public AdjustTenantMonthBudgetResult execute(CurrentUser actor, AdjustTenantMonthBudgetCommand command) {
        if (actor.role() != UserRole.CENTRAL_MASTER) {
            throw new BusinessException(MIL_FORBIDDEN);
        }
        String tenantId = BudgetParsingSupport.requireTenantId(command.getTenantId());
        LocalDate targetMonth = BudgetParsingSupport.parseYearMonth(command.getTargetMonth(), MIL_TARGET_MONTH_INVALID);
        long newAllocated = BudgetParsingSupport.parseRequiredNonNegativeLong(command.getAllocated());
        Long expectedAllocated = BudgetParsingSupport.parseOptionalNonNegativeLong(command.getExpectedAllocated());
        String changeReason = BudgetParsingSupport.normalizeChangeReason(command.getChangeReason());

        TxOutcome outcome = transactionTemplate.execute(status -> executeInTransaction(
                actor.userId(), tenantId, targetMonth, newAllocated, expectedAllocated, changeReason));
        if (outcome == null) {
            throw new IllegalStateException("예산 조정 트랜잭션 결과가 비어 있습니다.");
        }

        // D-MIL-21: 대여소 대상 일괄 변경/재판정은 예산 행 잠금 밖(커밋 후)에서 수행한다.
        runFollowUpSafely(outcome);
        return outcome.result();
    }

    private TxOutcome executeInTransaction(
            String actorId,
            String tenantId,
            LocalDate targetMonth,
            long newAllocated,
            @Nullable Long expectedAllocated,
            @Nullable String changeReason) {
        int fiscalYear = targetMonth.getYear();
        if (fiscalYear < 2000 || fiscalYear > 2999) {
            throw new BusinessException(MIL_TARGET_MONTH_INVALID);
        }

        // 1) 회계연도 총예산 행 잠금을 먼저 잡은 뒤 DB 시각으로 당월 여부를 검증한다(월말 경계 경합 방지).
        AnnualBudget annual = budgetLedgerRepository.lockOrCreateAnnualBudget(fiscalYear);
        Instant now = databaseTime.now();
        LocalDate currentMonth = BudgetParsingSupport.currentKstMonth(now);
        if (!targetMonth.equals(currentMonth)) {
            throw new BusinessException(MIL_TARGET_MONTH_INVALID);
        }

        // 2) 지자체 상태 사본 확인(tenant 미호출, D-MIL-19)
        String tenantStatusText = budgetLedgerRepository
                .findTenantSnapshotStatus(tenantId)
                .orElseThrow(() -> new BusinessException(MIL_BUDGET_NOT_READY));
        if (TenantStatus.ENDED.name().equals(tenantStatusText)) {
            throw new BusinessException(MIL_TENANT_ENDED);
        }

        Long totalBudget = annual.getTotalBudget();
        if (totalBudget == null) {
            throw new BusinessException(MIL_BUDGET_NOT_READY);
        }

        // 3) 그달 월 배정 계획 및 지자체 배정 저장 상태 확인(F-MIL-02 E3)
        MonthPlan plan = monthPlanRepository
                .findById(targetMonth)
                .orElseThrow(() -> new BusinessException(MIL_BUDGET_NOT_READY));
        if (plan.getPlanStatus() != PlanStatus.PLANNED) {
            throw new BusinessException(MIL_BUDGET_NOT_READY);
        }

        TenantMonthId id = new TenantMonthId(targetMonth, tenantId);
        Optional<MonthPlanTenant> planTenant = monthPlanTenantRepository.findById(id);
        if (planTenant.isPresent() && !planTenant.get().isSaved()) {
            throw new BusinessException(MIL_BUDGET_NOT_READY);
        }

        // 4) 기존 월 예산 행 잠금(FOR UPDATE, 동시 적립 덮어쓰기 방지) 후 대조(expectedAllocated) 및 지급 총액 하한 검증
        Optional<TenantMonthBudget> existingOpt = budgetLedgerRepository.lockTenantMonthBudget(targetMonth, tenantId);
        Long currentAllocated = existingOpt.map(TenantMonthBudget::getAllocated).orElse(null);
        if (!Objects.equals(expectedAllocated, currentAllocated)) {
            throw new BusinessException(MIL_BUDGET_CHANGED);
        }

        long paidTotal = existingOpt.map(TenantMonthBudget::getPaidTotal).orElse(0L);
        if (newAllocated < paidTotal) {
            throw new BusinessException(MIL_BUDGET_BELOW_PAID);
        }

        // 5) 단일 SQL 스냅샷으로 미배정 남은 예산 한도 검증(F-MIL-02 E4)
        BudgetSnapshot snapshot = budgetLedgerRepository.readBudgetSnapshot(fiscalYear, targetMonth);
        long remainingBudget = totalBudget - snapshot.yearPaidTotal() + annual.getExpiredEarnedTotal();
        long unallocatedBefore = remainingBudget - snapshot.currentMonthRemaining() - snapshot.unsavedPlannedAmount();

        long delta = newAllocated - (currentAllocated == null ? 0L : currentAllocated);
        if (delta > unallocatedBefore) {
            throw new BusinessException(MIL_UNALLOCATED_EXCEEDED, "미배정 남은 예산(" + unallocatedBefore + "P)을 넘습니다.");
        }

        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));
        int minPayout = latestRule.getMinPayout();

        TenantMonthBudget saved;
        AdjustTransition transition;
        if (existingOpt.isEmpty()) {
            TenantMonthBudget created =
                    TenantMonthBudget.create(targetMonth, tenantId, newAllocated, AllocType.ADJUSTED, minPayout, now);
            saved = tenantMonthBudgetRepository.saveAndFlush(created);
            transition = saved.getStatus() == BudgetStatus.EXHAUSTED
                    ? AdjustTransition.BECAME_EXHAUSTED
                    : AdjustTransition.RESUMED_NORMAL;
        } else {
            TenantMonthBudget existing = existingOpt.get();
            transition = existing.adjust(newAllocated, minPayout, now);
            saved = tenantMonthBudgetRepository.saveAndFlush(existing);
        }

        budgetChangeRepository.saveAndFlush(BudgetChange.monthAdjust(
                targetMonth, tenantId, currentAllocated, newAllocated, changeReason, actorId, now));

        if (transition == AdjustTransition.BECAME_EXHAUSTED) {
            MileageAlertEvents.publishBudgetExhausted(
                    outbox, tenantId, targetMonth, saved.remaining(), saved.getExhaustSeq(), now);
        }

        long unallocatedAfter = unallocatedBefore - delta;
        AdjustTenantMonthBudgetResult result = AdjustTenantMonthBudgetResult.builder()
                .tenantId(tenantId)
                .targetMonth(BudgetParsingSupport.formatMonth(targetMonth))
                .allocated(saved.getAllocated())
                .allocType(saved.getAllocType().name())
                .paidTotal(saved.getPaidTotal())
                .status(saved.getStatus().name())
                .unallocatedRemaining(unallocatedAfter)
                .build();
        return new TxOutcome(result, targetMonth, transition, saved.getExhaustSeq());
    }

    private void runFollowUpSafely(TxOutcome outcome) {
        try {
            if (outcome.transition() == AdjustTransition.BECAME_EXHAUSTED) {
                stationTargetRejudgePort.stopTargetsOnBudgetExhausted(
                        outcome.result().getTenantId(), outcome.targetMonth(), outcome.exhaustSeq());
            } else if (outcome.transition() == AdjustTransition.RESUMED_NORMAL) {
                stationTargetRejudgePort.rejudgeTargetsOnBudgetResumed(
                        outcome.result().getTenantId(), outcome.targetMonth());
            }
        } catch (RuntimeException e) {
            log.warn(
                    "예산 조정 후 대여소 대상 후속 처리 실패 tenantId={} month={}: {}",
                    outcome.result().getTenantId(),
                    outcome.targetMonth(),
                    e.getMessage());
        }
    }

    private record TxOutcome(
            AdjustTenantMonthBudgetResult result, LocalDate targetMonth, AdjustTransition transition, int exhaustSeq) {}
}
