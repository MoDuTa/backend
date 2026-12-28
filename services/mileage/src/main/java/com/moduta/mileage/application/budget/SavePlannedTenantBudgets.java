package com.moduta.mileage.application.budget;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.domain.budget.AllocType;
import com.moduta.mileage.domain.budget.BudgetChange;
import com.moduta.mileage.domain.budget.BudgetChangeRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository.UnsavedPlanTenant;
import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-10 7~8단계: 월 배정 계획의 미저장 지자체를 지자체별 독립 트랜잭션으로 저장하고 후속 처리를 실행한다.
 *
 * <p>한 지자체 저장이 실패해도 나머지 지자체는 계속 진행하며, 누락된 지자체는 1분 주기 보충 스케줄이 이어서 처리한다.
 */
@Component
@RequiredArgsConstructor
class SavePlannedTenantBudgets {

    private static final Logger log = LoggerFactory.getLogger(SavePlannedTenantBudgets.class);

    private final TransactionTemplate transactionTemplate;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final TenantMonthBudgetRepository tenantMonthBudgetRepository;
    private final BudgetChangeRepository budgetChangeRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final Outbox outbox;
    private final DatabaseTime databaseTime;
    private final WaitingEarnProcessorPort waitingEarnProcessorPort;
    private final StationTargetRejudgePort stationTargetRejudgePort;

    int saveAllUnsaved(LocalDate targetMonth) {
        List<UnsavedPlanTenant> unsavedList = budgetLedgerRepository.findUnsavedPlanTenants(targetMonth);
        int savedCount = 0;
        for (UnsavedPlanTenant entry : unsavedList) {
            try {
                Boolean saved = transactionTemplate.execute(
                        status -> saveOneTenant(targetMonth, entry.tenantId(), entry.plannedAmount()));
                if (Boolean.TRUE.equals(saved)) {
                    savedCount++;
                    runPostSaveFollowUpSafely(entry.tenantId(), targetMonth);
                }
            } catch (RuntimeException e) {
                log.warn(
                        "F-MIL-10 지자체 월 예산 자동 배정 저장 실패 tenantId={} month={}: {}",
                        entry.tenantId(),
                        targetMonth,
                        e.getMessage());
            }
        }
        return savedCount;
    }

    private boolean saveOneTenant(LocalDate targetMonth, String tenantId, long plannedAmount) {
        Instant now = databaseTime.now();
        if (!BudgetParsingSupport.currentKstMonth(now).equals(targetMonth)) {
            return false;
        }
        if (!budgetLedgerRepository.markPlanTenantSaved(targetMonth, tenantId, now)) {
            return false;
        }
        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));
        TenantMonthBudget budget = TenantMonthBudget.create(
                targetMonth, tenantId, plannedAmount, AllocType.AUTO, latestRule.getMinPayout(), now);
        tenantMonthBudgetRepository.saveAndFlush(budget);
        budgetChangeRepository.saveAndFlush(BudgetChange.monthAuto(targetMonth, tenantId, plannedAmount, now));

        if (budget.getStatus() == BudgetStatus.EXHAUSTED) {
            MileageAlertEvents.publishBudgetExhausted(
                    outbox, tenantId, targetMonth, budget.remaining(), budget.getExhaustSeq(), now);
        }
        return true;
    }

    private void runPostSaveFollowUpSafely(String tenantId, LocalDate targetMonth) {
        try {
            waitingEarnProcessorPort.processWaitingEarns(tenantId, targetMonth);
        } catch (RuntimeException e) {
            log.warn("F-MIL-10 배정 후 적립 대기 처리 실패 tenantId={} month={}: {}", tenantId, targetMonth, e.getMessage());
        }
        try {
            stationTargetRejudgePort.rejudgeTargetsOnBudgetResumed(tenantId, targetMonth);
        } catch (RuntimeException e) {
            log.warn("F-MIL-10 배정 후 대여소 대상 재판정 실패 tenantId={} month={}: {}", tenantId, targetMonth, e.getMessage());
        }
    }
}
