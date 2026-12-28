package com.moduta.mileage.application.target;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.application.target.TargetDecisionSupport.Decision;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.MonthPlanTenant;
import com.moduta.mileage.domain.budget.MonthPlanTenantRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import com.moduta.mileage.domain.target.DecideCause;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetRepository.StationTargetInsert;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-05 마일리지 대상 대여소 판정 (EV-PRD-01 마일리지 정책 수신 처리).
 *
 * <p>사본에 없는 지자체의 정책을 받으면 트랜잭션 밖에서 API-TNT-29를 한 번 조회해 사본을 초기화한다.
 * 이후 트랜잭션 안에서 더 큰 policy_seq일 때만 tenant_policy와 station_target을 저장한다.
 */
@Service
@RequiredArgsConstructor
public class ApplyMileagePolicy {

    private static final Logger log = LoggerFactory.getLogger(ApplyMileagePolicy.class);

    private final TenantPort tenantPort;
    private final RecoverTenantStatusHistory recoverTenantStatusHistory;
    private final WaitingEarnProcessorPort waitingEarnProcessorPort;
    private final TenantSnapshotRepository snapshotRepository;
    private final TargetRepository targetRepository;
    private final TenantMonthBudgetRepository tenantMonthBudgetRepository;
    private final MonthPlanRepository monthPlanRepository;
    private final MonthPlanTenantRepository monthPlanTenantRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final TransactionTemplate transactionTemplate;
    private final DatabaseTime databaseTime;

    /** EV-PRD-01 정책 회차를 반영한다. 반영했으면 true, 오래된 순번·미존재 지자체면 false. */
    public boolean execute(Command command) {
        SnapshotInitOutcome init = ensureTenantSnapshotExists(command.tenantId());
        if (!init.ready()) {
            return false;
        }

        Boolean applied = transactionTemplate.execute(status -> applyInTransaction(command));
        boolean saved = Boolean.TRUE.equals(applied);
        // 최초 사본·이력 초기화가 있었다면 정책 저장 트랜잭션 커밋 후에 이력 대기 적립을 재개한다
        if (init.historyRecovered()) {
            try {
                waitingEarnProcessorPort.processWaitingHistory(command.tenantId());
            } catch (RuntimeException e) {
                log.warn("F-MIL-05 최초 정책 저장 후 이력 대기 적립 재개 실패 tenantId={}: {}", command.tenantId(), e.getMessage());
            }
        }
        return saved;
    }

    private SnapshotInitOutcome ensureTenantSnapshotExists(String tenantId) {
        Optional<TenantSnapshotRow> existing = snapshotRepository.findByTenantId(tenantId);
        // ERD 3.10: 예정만 먼저 받은 지자체(current_status IS NULL)는 사본에 없는 지자체로 본다
        if (existing.isPresent() && existing.get().currentStatus() != null) {
            return new SnapshotInitOutcome(true, false);
        }
        // F-MIL-05 5단계: 사본에 없는 지자체의 EV-PRD-01을 받으면 트랜잭션 밖에서 API-TNT-29를 한 번 부른다
        Optional<TenantStatusSnapshot> fetched = tenantPort.fetchStatus(tenantId);
        if (fetched.isEmpty()) {
            // 404 또는 무응답: 사본을 만들지 않고 그 지자체의 정책을 반영하지 않는다
            return new SnapshotInitOutcome(false, false);
        }
        TenantStatusSnapshot snap = fetched.get();
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = databaseTime.now();
            snapshotRepository.upsertSnapshot(
                    tenantId,
                    true,
                    snap.operationStatus(),
                    snap.earnAllowed(),
                    snap.appliedNo(),
                    snap.appliedAt(),
                    snap.latestChangeNo(),
                    snap.reservationNo(),
                    snap.scheduledStatus(),
                    snap.scheduledEarnAllowed(),
                    snap.scheduledAt(),
                    now);
            snapshotRepository.recomputeHistoryVerification(tenantId, null);
        });
        // 사본을 처음 구성할 때 트랜잭션 밖에서 API-TNT-31로 등록부터 이력을 채운다(대기 적립 재개는 정책 저장 후 실행)
        boolean historyRecovered = recoverTenantStatusHistory.execute(tenantId, false);
        return new SnapshotInitOutcome(true, historyRecovered);
    }

    private boolean applyInTransaction(Command command) {
        Instant now = databaseTime.now();
        LocalDate currentMonth = TargetDecisionSupport.currentKstMonth(now);

        // tenant_policy 행을 먼저 갱신(잠금)해 재판정 트랜잭션과 직렬화한 뒤 최신 지자체 상태·예산을 읽는다
        boolean newer = targetRepository.upsertTenantPolicyIfNewer(
                command.tenantId(),
                command.policySeq(),
                command.policyId(),
                command.modelVersion(),
                command.forecastAt(),
                command.validFrom(),
                command.validTo(),
                command.stations().size(),
                now);
        if (!newer) {
            return false;
        }

        TenantSnapshotRow snapshot =
                snapshotRepository.findByTenantId(command.tenantId()).orElse(null);
        if (snapshot == null) {
            return false;
        }

        TenantMonthBudget budget = tenantMonthBudgetRepository
                .findById(new TenantMonthId(currentMonth, command.tenantId()))
                .orElse(null);
        // ERD 3.9(F-MIL-05 3단계·D-MIL-20): 그달 배정 저장 전이어도 POLICY 행(안전 범위 적용 AI 금액)은 저장하고
        // 대상 구분만 NONE(0P)으로 둔다. 배정 저장 뒤 F-MIL-10이 BUDGET_RESUME으로 다시 판정하고,
        // F-MIL-06 E3 적립 대기 재개 시 그 시각의 정책 이력을 읽을 수 있어야 한다.
        boolean allocationPending = budget == null && isAllocationPendingForTenant(currentMonth, command.tenantId());

        PayoutRule latestRule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        for (StationPolicyItem station : command.stations()) {
            int aiRent = TargetDecisionSupport.applySafetyBounds(station.rentPaid(), station.rentAmount(), latestRule);
            int aiReturn =
                    TargetDecisionSupport.applySafetyBounds(station.returnPaid(), station.returnAmount(), latestRule);
            Decision decision = allocationPending
                    ? Decision.NONE
                    : TargetDecisionSupport.decide(aiRent, aiReturn, latestRule, snapshot, budget);
            targetRepository.insertStationTargetIfAbsent(new StationTargetInsert(
                    command.tenantId(),
                    station.stationId(),
                    command.policyId(),
                    command.policySeq(),
                    command.modelVersion(),
                    command.validFrom(),
                    command.validTo(),
                    aiRent,
                    aiReturn,
                    latestRule.getRuleId(),
                    decision.targetType(),
                    decision.expectedRent(),
                    decision.expectedReturn(),
                    DecideCause.POLICY,
                    0L,
                    now));
        }
        return true;
    }

    private boolean isAllocationPendingForTenant(LocalDate currentMonth, String tenantId) {
        Optional<MonthPlan> planOpt = monthPlanRepository.findById(currentMonth);
        if (planOpt.isEmpty()) {
            return true;
        }
        if (planOpt.get().getPlanStatus() == PlanStatus.NO_BUDGET) {
            return false;
        }
        Optional<MonthPlanTenant> planTenantOpt =
                monthPlanTenantRepository.findById(new TenantMonthId(currentMonth, tenantId));
        return planTenantOpt.isPresent() && !planTenantOpt.get().isSaved();
    }

    private record SnapshotInitOutcome(boolean ready, boolean historyRecovered) {}

    public record Command(
            String tenantId,
            long policySeq,
            String policyId,
            String modelVersion,
            Instant forecastAt,
            Instant validFrom,
            Instant validTo,
            List<StationPolicyItem> stations) {}

    public record StationPolicyItem(
            String stationId,
            boolean rentPaid,
            @Nullable BigDecimal rentAmount,
            boolean returnPaid,
            @Nullable BigDecimal returnAmount) {}
}
