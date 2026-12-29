package com.moduta.mileage.application.earn;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.budget.MileageAlertEvents;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.domain.budget.BudgetLedgerRepository;
import com.moduta.mileage.domain.budget.BudgetStatus;
import com.moduta.mileage.domain.budget.MonthPlan;
import com.moduta.mileage.domain.budget.MonthPlanRepository;
import com.moduta.mileage.domain.budget.MonthPlanTenant;
import com.moduta.mileage.domain.budget.MonthPlanTenantRepository;
import com.moduta.mileage.domain.budget.PlanStatus;
import com.moduta.mileage.domain.budget.TenantMonthBudget;
import com.moduta.mileage.domain.budget.TenantMonthBudgetRepository;
import com.moduta.mileage.domain.budget.TenantMonthId;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantStatusAtTime;
import com.moduta.mileage.domain.earn.EarnReconcileRepository;
import com.moduta.mileage.domain.earn.EarnReconcileRepository.EarnRecheckInsert;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.MileageAccountRow;
import com.moduta.mileage.domain.earn.EarnRepository.RentalEarnRow;
import com.moduta.mileage.domain.earn.EarnSide;
import com.moduta.mileage.domain.rule.PayoutRule;
import com.moduta.mileage.domain.rule.PayoutRuleRepository;
import com.moduta.mileage.domain.target.TargetRepository;
import com.moduta.mileage.domain.target.TargetRepository.StationTargetAtTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-12 3단계 적용 이력 복구 대조(D-MIL-41).
 *
 * <p>복구된 tenant_status_history와 다르게 판정된 DONE 대여 건을 찾아, 누락 지급은 한도·처리 월 예산 안에서
 * 보완하고(잠재 지급액 미가산, 최초 양수 시만 EV-MIL-02), 과다 지급은 자동 차감 없이 이상 건(OVERPAID)으로만 남긴다.
 */
@Service
@RequiredArgsConstructor
public class RecheckRecoveredEarns {

    private static final Logger log = LoggerFactory.getLogger(RecheckRecoveredEarns.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long MIN_RIDE_SECONDS = 300L;
    private static final String END_REASON_RETURNED = "RETURNED";
    private static final String ZERO_REASON_TENANT_STOPPED = "TENANT_STOPPED";

    private final TransactionTemplate transactionTemplate;
    private final EarnReconcileRepository earnReconcileRepository;
    private final EarnRepository earnRepository;
    private final TenantSnapshotRepository snapshotRepository;
    private final TargetRepository targetRepository;
    private final BudgetLedgerRepository budgetLedgerRepository;
    private final TenantMonthBudgetRepository tenantMonthBudgetRepository;
    private final MonthPlanRepository monthPlanRepository;
    private final MonthPlanTenantRepository monthPlanTenantRepository;
    private final PayoutRuleRepository payoutRuleRepository;
    private final Outbox outbox;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;
    private final StationTargetRejudgePort stationTargetRejudgePort;

    /** 지자체의 적용 이력 불일치 DONE 대여 건을 재판정하고 처리 건수와 미완료(보류·실패) 여부를 돌려준다. */
    public RecheckSummary execute(String tenantId) {
        List<String> rentalIds = earnReconcileRepository.findDoneRentalsWithHistoryMismatch(tenantId);
        int processed = 0;
        boolean hasUnfinished = false;
        for (String rentalId : rentalIds) {
            try {
                TxOutcome outcome = transactionTemplate.execute(status -> recheckOneInTx(tenantId, rentalId));
                processed++;
                if (outcome != null) {
                    if (outcome.deferred()) {
                        hasUnfinished = true;
                    }
                    if (outcome.exhaustion() != null) {
                        notifyExhaustedAfterCommit(outcome.exhaustion());
                    }
                }
            } catch (RuntimeException e) {
                hasUnfinished = true;
                log.warn("F-MIL-12 이력 복구 재판정 실패 tenantId={} rentalId={}: {}", tenantId, rentalId, e.getMessage());
            }
        }
        return new RecheckSummary(processed, hasUnfinished);
    }

    private TxOutcome recheckOneInTx(String tenantId, String rentalId) {
        // 잠금 순서 1: rental_earn
        Optional<RentalEarnRow> rowOpt = earnRepository.lockRentalEarn(rentalId);
        if (rowOpt.isEmpty()) {
            return TxOutcome.done(null);
        }
        RentalEarnRow row = rowOpt.get();
        if (!"DONE".equals(row.status())
                || row.skipReason() != null
                || !END_REASON_RETURNED.equals(row.endReason())
                || row.lateReturn()
                || row.returnedAt() == null
                || row.returnStationId() == null
                || Duration.between(row.rideStartedAt(), row.returnedAt()).toSeconds() < MIN_RIDE_SECONDS) {
            return TxOutcome.done(null);
        }

        // 잠금 순서 2: mileage_account
        MileageAccountRow account = earnRepository.lockOrCreateAccount(row.userId());
        Instant now = databaseTime.now();
        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);

        // 잠금 순서 3: tenant_month_budget
        Optional<TenantMonthBudget> budgetOpt = budgetLedgerRepository.lockTenantMonthBudget(currentMonth, tenantId);
        boolean allocationPending = budgetOpt.isEmpty() && isAllocationPendingForTenant(currentMonth, tenantId);

        Optional<TenantStatusAtTime> rentStatusOpt = snapshotRepository.findStatusAt(tenantId, row.rideStartedAt());
        Optional<TenantStatusAtTime> returnStatusOpt = snapshotRepository.findStatusAt(tenantId, row.returnedAt());
        PayoutRule rule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));

        int rentPaidBefore = row.rentPaid() == null ? 0 : row.rentPaid();
        int returnPaidBefore = row.returnPaid() == null ? 0 : row.returnPaid();
        LocalDate limitDate = row.returnedAt().atOffset(KST).toLocalDate();
        LocalDate limitMonthFirst = limitDate.withDayOfMonth(1);
        int dailyEarned = earnRepository.sumDailyEarned(row.userId(), limitDate);
        int monthlyEarned =
                earnRepository.sumMonthlyEarned(row.userId(), limitMonthFirst, limitMonthFirst.plusMonths(1));

        int remainingRide = Math.max(0, rule.getRideLimit() - (rentPaidBefore + returnPaidBefore));
        int remainingDaily = Math.max(0, rule.getDailyLimit() - dailyEarned);
        int remainingMonthly = Math.max(0, rule.getMonthlyLimit() - monthlyEarned);

        TenantMonthBudget budget = budgetOpt.orElse(null);
        boolean budgetNormal = budget != null && budget.getStatus() == BudgetStatus.NORMAL;
        long remainingBudget = (budget != null && budget.getStatus() == BudgetStatus.NORMAL) ? budget.remaining() : 0L;

        int totalSupplement = 0;
        int newRentPaid = rentPaidBefore;
        int newReturnPaid = returnPaidBefore;
        boolean deferred = false;

        // 대여 건(RENT) 먼저 재판정
        if (rentStatusOpt.isPresent()) {
            TenantStatusAtTime actualRent = rentStatusOpt.get();
            if (shouldCheckSide(tenantId, rentalId, EarnSide.RENT, row.rentAppliedNo(), actualRent.appliedNo())) {
                Optional<StationTargetAtTime> targetOpt =
                        targetRepository.findValidTargetAt(tenantId, row.rentStationId(), row.rideStartedAt());
                int rejudged = (actualRent.earnAllowed() && targetOpt.isPresent())
                        ? targetOpt.get().aiRentAmount()
                        : 0;
                SideRecheckOutcome rentOutcome = processSideRecheck(
                        row,
                        account,
                        EarnSide.RENT,
                        actualRent,
                        row.rentStationId(),
                        rentPaidBefore,
                        row.rentZeroReason(),
                        rejudged,
                        limitDate,
                        remainingRide,
                        remainingDaily,
                        remainingMonthly,
                        budgetNormal,
                        remainingBudget,
                        allocationPending,
                        now);
                if (rentOutcome.deferred()) {
                    deferred = true;
                }
                int supplement = rentOutcome.supplement();
                if (supplement > 0) {
                    totalSupplement += supplement;
                    newRentPaid += supplement;
                    remainingRide -= supplement;
                    remainingDaily -= supplement;
                    remainingMonthly -= supplement;
                    remainingBudget -= supplement;
                }
            }
        }

        // 반납 건(RETURN) 다음 재판정
        if (returnStatusOpt.isPresent()) {
            TenantStatusAtTime actualReturn = returnStatusOpt.get();
            if (shouldCheckSide(tenantId, rentalId, EarnSide.RETURN, row.returnAppliedNo(), actualReturn.appliedNo())) {
                Optional<StationTargetAtTime> targetOpt =
                        targetRepository.findValidTargetAt(tenantId, row.returnStationId(), row.returnedAt());
                int rejudged = (actualReturn.earnAllowed() && targetOpt.isPresent())
                        ? targetOpt.get().aiReturnAmount()
                        : 0;
                SideRecheckOutcome returnOutcome = processSideRecheck(
                        row,
                        account,
                        EarnSide.RETURN,
                        actualReturn,
                        row.returnStationId(),
                        returnPaidBefore,
                        row.returnZeroReason(),
                        rejudged,
                        limitDate,
                        remainingRide,
                        remainingDaily,
                        remainingMonthly,
                        budgetNormal,
                        remainingBudget,
                        allocationPending,
                        now);
                if (returnOutcome.deferred()) {
                    deferred = true;
                }
                int supplement = returnOutcome.supplement();
                if (supplement > 0) {
                    totalSupplement += supplement;
                    newReturnPaid += supplement;
                }
            }
        }

        if (totalSupplement <= 0) {
            return new TxOutcome(deferred, null);
        }

        earnRepository.addEarnedBalance(row.userId(), totalSupplement);

        PostTxExhaustion postTxExhaustion = null;
        if (budget != null) {
            // F-MIL-12 3단계: 이미 집계한 잠재 지급액은 중복 반영하지 않는다(potentialDelta = 0)
            boolean becameExhausted = budget.applyEarn(totalSupplement, 0, rule.getMinPayout(), now);
            tenantMonthBudgetRepository.saveAndFlush(budget);
            if (becameExhausted) {
                MileageAlertEvents.publishBudgetExhausted(
                        outbox, tenantId, currentMonth, budget.remaining(), budget.getExhaustSeq(), now);
                postTxExhaustion = new PostTxExhaustion(tenantId, currentMonth, budget.getExhaustSeq());
            }
        }

        if (!row.notified()) {
            MileageAlertEvents.publishEarned(outbox, row.userId(), tenantId, rentalId, newRentPaid, newReturnPaid, now);
            earnRepository.markNotified(rentalId);
        }

        return new TxOutcome(deferred, postTxExhaustion);
    }

    private boolean shouldCheckSide(
            String tenantId, String rentalId, EarnSide side, @Nullable Long recordedAppliedNo, long actualAppliedNo) {
        if (recordedAppliedNo != null && recordedAppliedNo == actualAppliedNo) {
            return false;
        }
        return !earnReconcileRepository.existsRecheck(tenantId, rentalId, side, actualAppliedNo);
    }

    private SideRecheckOutcome processSideRecheck(
            RentalEarnRow row,
            MileageAccountRow account,
            EarnSide side,
            TenantStatusAtTime actualStatus,
            String stationId,
            int paidBefore,
            @Nullable String zeroReasonBefore,
            int rejudgedAmount,
            LocalDate limitDate,
            int remainingRide,
            int remainingDaily,
            int remainingMonthly,
            boolean budgetNormal,
            long remainingBudget,
            boolean allocationPending,
            Instant now) {
        // 과다 지급: 자동 차감·예산 복원 없이 이상 건만 1회 기록
        if (rejudgedAmount < paidBefore && !actualStatus.earnAllowed()) {
            earnReconcileRepository.insertRecheckIfAbsent(new EarnRecheckInsert(
                    row.tenantId(),
                    row.rentalId(),
                    side,
                    actualStatus.appliedNo(),
                    "OVERPAID",
                    paidBefore,
                    rejudgedAmount,
                    0,
                    null,
                    ZERO_REASON_TENANT_STOPPED,
                    now));
            return SideRecheckOutcome.none();
        }

        // 누락 지급: 당시 운영 상태 오류(TENANT_STOPPED)로 빠진 금액만 보완한다(예산·한도 제외 건 제외, 탈퇴 제외)
        if (rejudgedAmount <= paidBefore
                || !ZERO_REASON_TENANT_STOPPED.equals(zeroReasonBefore)
                || account.withdrawn()) {
            return SideRecheckOutcome.none();
        }

        // 처리 월 배정 저장 전이면 LIMITED로 영구 종결하지 않고 다음 대조에서 재시도한다(마감 차단)
        if (allocationPending) {
            return SideRecheckOutcome.deferredOutcome();
        }

        int diff = rejudgedAmount - paidBefore;
        int personalLimit = Math.min(remainingRide, Math.min(remainingDaily, remainingMonthly));
        int candidate = Math.min(diff, Math.max(0, personalLimit));
        // D-MIL-03: 남은 예산이 해당 건의 AI 산정 지급액(diff) 미만이면 부분 적립 없이 0P(LIMITED)
        int supplement = (candidate > 0 && budgetNormal && remainingBudget >= diff) ? candidate : 0;

        if (supplement <= 0) {
            earnReconcileRepository.insertRecheckIfAbsent(new EarnRecheckInsert(
                    row.tenantId(),
                    row.rentalId(),
                    side,
                    actualStatus.appliedNo(),
                    "LIMITED",
                    paidBefore,
                    rejudgedAmount,
                    0,
                    null,
                    null,
                    now));
            return SideRecheckOutcome.none();
        }

        String entryId = businessNumbers.next();
        boolean inserted = earnReconcileRepository.insertRecheckIfAbsent(new EarnRecheckInsert(
                row.tenantId(),
                row.rentalId(),
                side,
                actualStatus.appliedNo(),
                "SUPPLEMENTED",
                paidBefore,
                rejudgedAmount,
                supplement,
                entryId,
                null,
                now));
        if (!inserted) {
            return SideRecheckOutcome.none();
        }

        earnRepository.insertRecheckEarnLedgerIfAbsent(
                entryId,
                row.userId(),
                row.tenantId(),
                supplement,
                now,
                row.rentalId(),
                side,
                stationId,
                limitDate,
                actualStatus.appliedNo());
        earnRepository.applySupplementToRentalEarn(
                row.rentalId(), side, actualStatus.appliedNo(), rejudgedAmount, paidBefore + supplement);
        return new SideRecheckOutcome(supplement, false);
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

    private void notifyExhaustedAfterCommit(PostTxExhaustion exhaustion) {
        try {
            stationTargetRejudgePort.stopTargetsOnBudgetExhausted(
                    exhaustion.tenantId(), exhaustion.targetMonth(), exhaustion.exhaustSeq());
        } catch (RuntimeException e) {
            log.warn(
                    "F-MIL-12 보완 적립 소진 중단 후 대여소 대상 일괄 중단 실패 tenantId={} month={}: {}",
                    exhaustion.tenantId(),
                    exhaustion.targetMonth(),
                    e.getMessage());
        }
    }

    public record RecheckSummary(int processedCount, boolean hasUnfinished) {}

    private record SideRecheckOutcome(int supplement, boolean deferred) {
        static SideRecheckOutcome none() {
            return new SideRecheckOutcome(0, false);
        }

        static SideRecheckOutcome deferredOutcome() {
            return new SideRecheckOutcome(0, true);
        }
    }

    private record TxOutcome(boolean deferred, @Nullable PostTxExhaustion exhaustion) {
        static TxOutcome done(@Nullable PostTxExhaustion exhaustion) {
            return new TxOutcome(false, exhaustion);
        }
    }

    private record PostTxExhaustion(String tenantId, LocalDate targetMonth, int exhaustSeq) {}
}
