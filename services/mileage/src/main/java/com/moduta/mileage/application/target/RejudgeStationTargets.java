package com.moduta.mileage.application.target;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.target.TargetDecisionSupport.Decision;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import com.moduta.mileage.domain.target.DecideCause;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetRepository.PolicyStationBaseline;
import com.moduta.mileage.domain.target.TargetRepository.StationTargetInsert;
import com.moduta.mileage.domain.target.TargetRepository.TenantPolicyRow;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-05 대여소 마일리지 대상 일괄 재판정.
 *
 * <p>예산 소진 중단·예산 증액/배정 재개·지자체 상태 적용 확정 시 지자체 월 예산 행을 잠그지 않고
 * 바꾸기 직전의 최신 예산 상태와 지자체 상태를 다시 확인해 대상 이력을 저장한다(D-MIL-21).
 */
@Service
@RequiredArgsConstructor
public class RejudgeStationTargets implements StationTargetRejudgePort {

    private final TransactionTemplate transactionTemplate;
    private final TargetRepository targetRepository;
    private final TenantSnapshotRepository snapshotRepository;
    private final TenantMonthBudgetRepository tenantMonthBudgetRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final DatabaseTime databaseTime;

    @Override
    public void stopTargetsOnBudgetExhausted(String tenantId, LocalDate targetMonth, int exhaustSeq) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = databaseTime.now();
            rejudgeInternal(tenantId, targetMonth, DecideCause.BUDGET_STOP, exhaustSeq, now);
        });
    }

    @Override
    public void rejudgeTargetsOnBudgetResumed(String tenantId, LocalDate targetMonth) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = databaseTime.now();
            Optional<TenantMonthBudget> budgetOpt =
                    tenantMonthBudgetRepository.findById(new TenantMonthId(targetMonth, tenantId));
            // 지연된 재개 후속 처리가 이미 소진 상태인 예산을 만나면 다음 재개의 중복 키를 선점하지 않고 건너뛴다
            if (budgetOpt.isPresent()
                    && budgetOpt.get().getStatus() == com.moduta.mileage.domain.budget.BudgetStatus.EXHAUSTED) {
                return;
            }
            long causeNo = budgetOpt.map(b -> (long) b.getExhaustSeq()).orElse(0L);
            rejudgeInternal(tenantId, targetMonth, DecideCause.BUDGET_RESUME, causeNo, now);
        });
    }

    /**
     * F-MIL-05 5단계: EV-TNT-02 APPLY 또는 사본 대조에서 실제 상태가 바뀌었을 때 최신 유효 정책으로 대상을 재판정한다.
     *
     * <p>판정 시각(decided_at)은 이벤트 수신 시각이 아니라 적용 확정에 담긴 실제 적용 시각(appliedAt)으로 기록한다.
     */
    @Override
    public void rejudgeOnTenantApply(String tenantId, long appliedNo, Instant appliedAt) {
        transactionTemplate.executeWithoutResult(status -> {
            TenantSnapshotRow snapshot =
                    snapshotRepository.findByTenantId(tenantId).orElse(null);
            if (snapshot == null) {
                return;
            }
            DecideCause cause =
                    Boolean.TRUE.equals(snapshot.earnAllowed()) ? DecideCause.TENANT_RESUME : DecideCause.TENANT_STOP;
            LocalDate currentMonth = TargetDecisionSupport.currentKstMonth(databaseTime.now());
            rejudgeInternal(tenantId, currentMonth, cause, appliedNo, appliedAt);
        });
    }

    private void rejudgeInternal(
            String tenantId, LocalDate targetMonth, DecideCause cause, long causeNo, Instant decidedAt) {
        // tenant_policy 행을 잠가 정책 저장(EV-PRD-01)과 재판정을 직렬화한다(예산 행은 잠그지 않음, D-MIL-21)
        Optional<TenantPolicyRow> policyOpt = targetRepository.lockTenantPolicy(tenantId);
        if (policyOpt.isEmpty()) {
            return;
        }
        TenantPolicyRow policy = policyOpt.get();
        List<PolicyStationBaseline> baselines = targetRepository.findPolicyBaselines(tenantId, policy.lastPolicySeq());
        if (baselines.isEmpty()) {
            return;
        }

        // D-MIL-21: 예산 행을 잠그지 않고, 쓰기 직전에 최신 지자체 상태와 예산 상태를 다시 읽는다
        TenantSnapshotRow snapshot = snapshotRepository.findByTenantId(tenantId).orElse(null);
        TenantMonthBudget budget = tenantMonthBudgetRepository
                .findById(new TenantMonthId(targetMonth, tenantId))
                .orElse(null);
        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        for (PolicyStationBaseline baseline : baselines) {
            // F-MIL-05 2단계: 재판정 시에도 최신 지급 기준의 안전 범위(최소·최대 상한)를 다시 적용한다
            int effectiveAiRent = TargetDecisionSupport.applySafetyBounds(
                    baseline.aiRentAmount() > 0, java.math.BigDecimal.valueOf(baseline.aiRentAmount()), latestRule);
            int effectiveAiReturn = TargetDecisionSupport.applySafetyBounds(
                    baseline.aiReturnAmount() > 0, java.math.BigDecimal.valueOf(baseline.aiReturnAmount()), latestRule);
            Decision decision =
                    TargetDecisionSupport.decide(effectiveAiRent, effectiveAiReturn, latestRule, snapshot, budget);
            // D-MIL-21 경합 시(소진 중단 직후 증액 재개 등) ck_target_cause 제약 위반을 방지한다
            DecideCause effectiveCause = resolveEffectiveCause(cause, decision.targetType());
            targetRepository.insertStationTargetIfAbsent(new StationTargetInsert(
                    tenantId,
                    baseline.stationId(),
                    baseline.policyId(),
                    baseline.policySeq(),
                    baseline.modelVersion(),
                    baseline.validFrom(),
                    baseline.validTo(),
                    effectiveAiRent,
                    effectiveAiReturn,
                    latestRule.getRuleId(),
                    decision.targetType(),
                    decision.expectedRent(),
                    decision.expectedReturn(),
                    effectiveCause,
                    causeNo,
                    decidedAt));
        }
    }

    private static DecideCause resolveEffectiveCause(
            DecideCause requestedCause, com.moduta.mileage.domain.target.TargetType targetType) {
        if (targetType == com.moduta.mileage.domain.target.TargetType.NONE) {
            return requestedCause;
        }
        if (requestedCause == DecideCause.BUDGET_STOP) {
            return DecideCause.BUDGET_RESUME;
        }
        if (requestedCause == DecideCause.TENANT_STOP) {
            return DecideCause.TENANT_RESUME;
        }
        return requestedCause;
    }
}
