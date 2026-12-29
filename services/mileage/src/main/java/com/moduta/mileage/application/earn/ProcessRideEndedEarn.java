package com.moduta.mileage.application.earn;

import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.budget.MileageAlertEvents;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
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
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantStatusAtTime;
import com.moduta.mileage.domain.earn.EarnRepository;
import com.moduta.mileage.domain.earn.EarnRepository.MileageAccountRow;
import com.moduta.mileage.domain.earn.EarnRepository.RentalEarnDoneUpdate;
import com.moduta.mileage.domain.earn.EarnRepository.RentalEarnInsert;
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
 * F-MIL-06 반납 완료 마일리지 적립 및 적립 대기(예산·적용 이력) 재개 처리.
 *
 * <p>잠금 순서는 rental_earn → mileage_account → tenant_month_budget으로 고정해 2-pod 동시 처리 교착을 방지한다.
 * 소진 중단 전환 시 대여소 대상 일괄 중단(BUDGET_STOP)은 적립 트랜잭션 커밋 뒤 별도로 호출한다(D-MIL-21).
 */
@Service
@RequiredArgsConstructor
public class ProcessRideEndedEarn implements WaitingEarnProcessorPort {

    private static final Logger log = LoggerFactory.getLogger(ProcessRideEndedEarn.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long MIN_RIDE_SECONDS = 300L;
    private static final long POLICY_ARRIVAL_GRACE_SECONDS = 60L;
    private static final String END_REASON_RETURNED = "RETURNED";

    private final TransactionTemplate transactionTemplate;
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

    /** EV-RNT-03 대여 종료 이벤트를 수신해 적립(또는 대기)을 처리한다. */
    public void execute(Command command) {
        Optional<PostTxExhaustion> exhaustion = transactionTemplate.execute(status -> handleIncomingInTx(command));
        if (exhaustion != null) {
            exhaustion.ifPresent(this::notifyExhaustedAfterCommit);
        }
    }

    @Override
    public void processWaitingEarns(String tenantId, LocalDate targetMonth) {
        List<String> rentalIds = earnRepository.findWaitingBudgetRentalIds(tenantId);
        resumeWaitingRentals(rentalIds);
    }

    @Override
    public void processWaitingHistory(String tenantId) {
        List<String> rentalIds = earnRepository.findWaitingHistoryRentalIds(tenantId);
        resumeWaitingRentals(rentalIds);
    }

    private void resumeWaitingRentals(List<String> rentalIds) {
        for (String rentalId : rentalIds) {
            try {
                Optional<PostTxExhaustion> exhaustion = transactionTemplate.execute(status -> resumeOneInTx(rentalId));
                if (exhaustion != null) {
                    exhaustion.ifPresent(this::notifyExhaustedAfterCommit);
                }
            } catch (RuntimeException e) {
                log.warn("F-MIL-06 적립 대기 재개 실패 rentalId={}: {}", rentalId, e.getMessage());
            }
        }
    }

    private Optional<PostTxExhaustion> handleIncomingInTx(Command command) {
        Instant now = databaseTime.now();
        LocalDate recordDate = command.recordDate() != null
                ? command.recordDate()
                : command.eventOccurredAt().atOffset(KST).toLocalDate();
        boolean reconcileSource = "RECONCILE".equals(command.source());
        // ERD 3.12: returned_at·return_station_id는 반납(RETURNED)이 아닌 종료에서는 NULL로 저장한다
        boolean returned = END_REASON_RETURNED.equals(command.endReason());
        Instant effectiveReturnedAt = returned ? command.returnedAt() : null;
        String effectiveReturnStationId = returned ? command.returnStationId() : null;

        boolean inserted = earnRepository.insertRentalEarnIfAbsent(new RentalEarnInsert(
                command.rentalId(),
                command.tenantId(),
                command.userId(),
                now,
                command.source(),
                command.correction() ? null : now,
                command.correction() ? null : recordDate,
                command.correction() ? null : command.endReason(),
                command.correction() ? now : null,
                command.correction() ? recordDate : null,
                command.endReason(),
                command.lateReturn(),
                command.rideStartedAt(),
                command.rentStationId(),
                effectiveReturnedAt,
                effectiveReturnStationId,
                command.dueAt()));

        RentalEarnRow row = earnRepository
                .lockRentalEarn(command.rentalId())
                .orElseThrow(() -> new IllegalStateException("rental_earn 행이 존재하지 않습니다: " + command.rentalId()));

        if (inserted) {
            return evaluateLockedRental(row, command.correction(), now);
        }

        if (!command.correction()) {
            // 정정이 먼저 온 뒤 늦게 도착한 최초 종료: 대조용 최초 기록만 채우고 재판정하지 않는다
            if (row.firstReceivedAt() == null) {
                earnRepository.fillLateFirstMetadata(command.rentalId(), now, recordDate, command.endReason());
            } else if (reconcileSource && !recordDate.equals(row.firstRecordDate())) {
                earnRepository.alignFirstRecordDate(command.rentalId(), recordDate);
            }
            return Optional.empty();
        }

        // 정정 재전송: 이미 정정을 받았으면 무시한다(대조에서 온 경우 자정 경계 날짜만 보정)
        if (row.correctionReceivedAt() != null || row.correctionApplied()) {
            if (reconcileSource && !recordDate.equals(row.correctionRecordDate())) {
                earnRepository.alignCorrectionRecordDate(command.rentalId(), recordDate);
            }
            return Optional.empty();
        }
        int existingPaid =
                (row.rentPaid() == null ? 0 : row.rentPaid()) + (row.returnPaid() == null ? 0 : row.returnPaid());
        if (existingPaid > 0 || !"DONE".equals(row.status()) || END_REASON_RETURNED.equals(row.endReason())) {
            // ERD 3.12: 재판정 대상이 아니더라도 F-MIL-12 정정 건수 대조용 수신 시각·기록 날짜는 채운다
            earnRepository.fillCorrectionReceivedOnly(command.rentalId(), now, recordDate);
            return Optional.empty();
        }

        earnRepository.applyCorrectionMetadata(
                command.rentalId(),
                now,
                recordDate,
                command.endReason(),
                command.lateReturn(),
                effectiveReturnedAt,
                effectiveReturnStationId);
        RentalEarnRow refreshed = earnRepository
                .lockRentalEarn(command.rentalId())
                .orElseThrow(() -> new IllegalStateException("rental_earn 행이 존재하지 않습니다: " + command.rentalId()));
        return evaluateLockedRental(refreshed, true, now);
    }

    private Optional<PostTxExhaustion> resumeOneInTx(String rentalId) {
        Optional<RentalEarnRow> lockedOpt = earnRepository.lockRentalEarn(rentalId);
        if (lockedOpt.isEmpty() || !"WAITING".equals(lockedOpt.get().status())) {
            return Optional.empty();
        }
        RentalEarnRow row = lockedOpt.get();
        return evaluateLockedRental(
                row, row.correctionApplied() || row.correctionReceivedAt() != null, databaseTime.now());
    }

    private Optional<PostTxExhaustion> evaluateLockedRental(RentalEarnRow row, boolean correctionApplied, Instant now) {
        // 1. 기본 적립 자격 검증 (F-MIL-06 2단계, E2)
        if (!END_REASON_RETURNED.equals(row.endReason())) {
            markSkipped(row.rentalId(), correctionApplied, "NOT_RETURN", now);
            return Optional.empty();
        }
        if (row.lateReturn()) {
            markSkipped(row.rentalId(), correctionApplied, "LATE_RETURN", now);
            return Optional.empty();
        }
        Instant returnedAt = row.returnedAt();
        String returnStationId = row.returnStationId();
        if (returnedAt == null
                || returnStationId == null
                || Duration.between(row.rideStartedAt(), returnedAt).toSeconds() < MIN_RIDE_SECONDS) {
            markSkipped(row.rentalId(), correctionApplied, "SHORT_RIDE", now);
            return Optional.empty();
        }

        // 잠금 순서 2: mileage_account
        MileageAccountRow account = earnRepository.lockOrCreateAccount(row.userId());
        if (account.withdrawn()) {
            markSkipped(row.rentalId(), correctionApplied, "WITHDRAWN", now);
            return Optional.empty();
        }

        // 2. 적용 이력(E4)과 당월 예산(E3) 대기 여부 동시 확인
        TenantSnapshotRow snapshot =
                snapshotRepository.findByTenantId(row.tenantId()).orElse(null);
        Optional<TenantStatusAtTime> rentStatusOpt =
                snapshotRepository.findStatusAt(row.tenantId(), row.rideStartedAt());
        Optional<TenantStatusAtTime> returnStatusOpt = snapshotRepository.findStatusAt(row.tenantId(), returnedAt);
        boolean waitingHistory =
                snapshot == null || snapshot.historyGap() || rentStatusOpt.isEmpty() || returnStatusOpt.isEmpty();

        LocalDate currentMonth = now.atOffset(KST).toLocalDate().withDayOfMonth(1);
        // 잠금 순서 3: tenant_month_budget
        Optional<TenantMonthBudget> budgetOpt =
                budgetLedgerRepository.lockTenantMonthBudget(currentMonth, row.tenantId());
        boolean waitingBudget = budgetOpt.isEmpty() && isAllocationPendingForTenant(currentMonth, row.tenantId());

        if (waitingHistory || waitingBudget) {
            earnRepository.markWaiting(row.rentalId(), waitingBudget, waitingHistory);
            return Optional.empty();
        }

        // 3. 대여 건·반납 건 판정 (F-MIL-06 3~5단계)
        PayoutRule rule = payoutRuleRepository
                .findLatest()
                .orElseThrow(() -> new IllegalStateException("초기 마일리지 지급 기준이 존재하지 않습니다."));
        TenantStatusAtTime rentStatus = rentStatusOpt.orElseThrow();
        TenantStatusAtTime returnStatus = returnStatusOpt.orElseThrow();

        Optional<StationTargetAtTime> rentTargetOpt =
                targetRepository.findValidTargetAt(row.tenantId(), row.rentStationId(), row.rideStartedAt());
        Optional<StationTargetAtTime> returnTargetOpt =
                targetRepository.findValidTargetAt(row.tenantId(), returnStationId, returnedAt);

        // 10분 경계 직후 반납이 새 정책(EV-PRD-01)보다 먼저 도착한 경우: 유예 시간(60초) 내에는 0P 확정 대신 재시도 예외로 롤백한다
        if (returnTargetOpt.isEmpty()
                && returnStatus.earnAllowed()
                && now.isBefore(returnedAt.plusSeconds(POLICY_ARRIVAL_GRACE_SECONDS))) {
            Optional<TargetRepository.TenantPolicyRow> latestPolicy = targetRepository.findTenantPolicy(row.tenantId());
            if (latestPolicy.isEmpty() || !latestPolicy.get().validTo().isAfter(returnedAt)) {
                throw new PolicyNotYetArrivedException(row.tenantId(), row.rentalId(), returnedAt);
            }
        }

        int rentAi = (rentStatus.earnAllowed() && rentTargetOpt.isPresent())
                ? rentTargetOpt.get().aiRentAmount()
                : 0;
        int returnAi = (returnStatus.earnAllowed() && returnTargetOpt.isPresent())
                ? returnTargetOpt.get().aiReturnAmount()
                : 0;
        int potentialAmount = (int) Math.min((long) rentAi + returnAi, rule.getRideLimit());

        LocalDate limitDate = returnedAt.atOffset(KST).toLocalDate();
        LocalDate limitMonthFirst = limitDate.withDayOfMonth(1);
        int dailyEarned = earnRepository.sumDailyEarned(row.userId(), limitDate);
        int monthlyEarned =
                earnRepository.sumMonthlyEarned(row.userId(), limitMonthFirst, limitMonthFirst.plusMonths(1));

        int remainingRide = rule.getRideLimit();
        int remainingDaily = Math.max(0, rule.getDailyLimit() - dailyEarned);
        int remainingMonthly = Math.max(0, rule.getMonthlyLimit() - monthlyEarned);

        TenantMonthBudget budget = budgetOpt.orElse(null);
        boolean budgetAvailable = budget != null && budget.getStatus() == BudgetStatus.NORMAL;
        long remainingBudget = (budget != null && budget.getStatus() == BudgetStatus.NORMAL) ? budget.remaining() : 0L;

        // 대여 건 먼저 판정
        SideOutcome rentOutcome = judgeSide(
                rentStatus.earnAllowed(),
                rentTargetOpt.isPresent(),
                rentAi,
                remainingRide,
                remainingDaily,
                remainingMonthly,
                budget != null,
                budgetAvailable,
                remainingBudget);
        remainingRide -= rentOutcome.paid();
        remainingDaily -= rentOutcome.paid();
        remainingMonthly -= rentOutcome.paid();
        remainingBudget -= rentOutcome.paid();

        // 반납 건 다음 판정
        SideOutcome returnOutcome = judgeSide(
                returnStatus.earnAllowed(),
                returnTargetOpt.isPresent(),
                returnAi,
                remainingRide,
                remainingDaily,
                remainingMonthly,
                budget != null,
                budgetAvailable,
                remainingBudget);

        int totalPaid = rentOutcome.paid() + returnOutcome.paid();
        PostTxExhaustion postTxExhaustion = null;

        if (budget != null) {
            boolean becameExhausted = budget.applyEarn(totalPaid, potentialAmount, rule.getMinPayout(), now);
            tenantMonthBudgetRepository.saveAndFlush(budget);
            if (becameExhausted) {
                MileageAlertEvents.publishBudgetExhausted(
                        outbox, row.tenantId(), currentMonth, budget.remaining(), budget.getExhaustSeq(), now);
                postTxExhaustion = new PostTxExhaustion(row.tenantId(), currentMonth, budget.getExhaustSeq());
            }
        }

        if (rentOutcome.paid() > 0) {
            earnRepository.insertEarnLedgerIfAbsent(
                    businessNumbers.next(),
                    row.userId(),
                    row.tenantId(),
                    rentOutcome.paid(),
                    now,
                    row.rentalId(),
                    EarnSide.RENT,
                    row.rentStationId(),
                    limitDate);
        }
        if (returnOutcome.paid() > 0) {
            earnRepository.insertEarnLedgerIfAbsent(
                    businessNumbers.next(),
                    row.userId(),
                    row.tenantId(),
                    returnOutcome.paid(),
                    now,
                    row.rentalId(),
                    EarnSide.RETURN,
                    returnStationId,
                    limitDate);
        }
        if (totalPaid > 0) {
            earnRepository.addEarnedBalance(row.userId(), totalPaid);
        }

        boolean notified = row.notified();
        if (totalPaid > 0 && !notified) {
            MileageAlertEvents.publishEarned(
                    outbox,
                    row.userId(),
                    row.tenantId(),
                    row.rentalId(),
                    rentOutcome.paid(),
                    returnOutcome.paid(),
                    now);
            notified = true;
        }

        earnRepository.markDone(new RentalEarnDoneUpdate(
                row.rentalId(),
                correctionApplied,
                null,
                rentStatus.appliedNo(),
                rentTargetOpt.map(StationTargetAtTime::targetSeq).orElse(null),
                rentAi,
                rentOutcome.paid(),
                rentOutcome.zeroReason(),
                returnStatus.appliedNo(),
                returnTargetOpt.map(StationTargetAtTime::targetSeq).orElse(null),
                returnAi,
                returnOutcome.paid(),
                returnOutcome.zeroReason(),
                budget != null ? potentialAmount : null,
                budget != null ? currentMonth : null,
                notified,
                now));

        return Optional.ofNullable(postTxExhaustion);
    }

    private void markSkipped(String rentalId, boolean correctionApplied, String skipReason, Instant now) {
        earnRepository.markDone(new RentalEarnDoneUpdate(
                rentalId,
                correctionApplied,
                skipReason,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                null,
                0,
                null,
                null,
                null,
                false,
                now));
    }

    private SideOutcome judgeSide(
            boolean tenantEarnAllowed,
            boolean hasTarget,
            int aiAmount,
            int remainingRide,
            int remainingDaily,
            int remainingMonthly,
            boolean hasBudgetRow,
            boolean budgetNormal,
            long remainingBudget) {
        if (!tenantEarnAllowed) {
            return new SideOutcome(0, "TENANT_STOPPED");
        }
        if (!hasTarget || aiAmount <= 0) {
            return new SideOutcome(0, "NO_TARGET");
        }
        if (!hasBudgetRow) {
            return new SideOutcome(0, "NO_BUDGET");
        }
        int personalLimit = Math.min(remainingRide, Math.min(remainingDaily, remainingMonthly));
        if (personalLimit <= 0) {
            return new SideOutcome(0, "LIMIT");
        }
        // F-MIL-06 E1: 남은 예산이 해당 건의 AI 산정 지급액 미만이면 부분 적립 없이 0P
        if (!budgetNormal || remainingBudget < aiAmount) {
            return new SideOutcome(0, "BUDGET_SHORT");
        }
        int paid = Math.min(aiAmount, personalLimit);
        return new SideOutcome(paid, null);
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
                    "F-MIL-06 소진 중단 후 대여소 대상 일괄 중단 실패 tenantId={} month={}: {}",
                    exhaustion.tenantId(),
                    exhaustion.targetMonth(),
                    e.getMessage());
        }
    }

    private record SideOutcome(int paid, @Nullable String zeroReason) {}

    private record PostTxExhaustion(String tenantId, LocalDate targetMonth, int exhaustSeq) {}

    /** 10분 경계 직후 반납 시각을 담은 새 정책(EV-PRD-01)이 아직 도착하지 않아 Kafka 공통 재시도로 넘기기 위한 예외. */
    public static final class PolicyNotYetArrivedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        PolicyNotYetArrivedException(String tenantId, String rentalId, Instant returnedAt) {
            super("반납 시각(%s)을 포함하는 최신 마일리지 정책이 아직 도착하지 않았습니다: tenantId=%s rentalId=%s"
                    .formatted(returnedAt, tenantId, rentalId));
        }
    }

    public record Command(
            String tenantId,
            Instant eventOccurredAt,
            String rentalId,
            String userId,
            Instant rideStartedAt,
            String rentStationId,
            @Nullable Instant dueAt,
            @Nullable Instant returnedAt,
            @Nullable String returnStationId,
            String endReason,
            boolean lateReturn,
            boolean correction,
            String source,
            @Nullable LocalDate recordDate) {

        public Command(
                String tenantId,
                Instant eventOccurredAt,
                String rentalId,
                String userId,
                Instant rideStartedAt,
                String rentStationId,
                @Nullable Instant dueAt,
                @Nullable Instant returnedAt,
                @Nullable String returnStationId,
                String endReason,
                boolean lateReturn,
                boolean correction) {
            this(
                    tenantId,
                    eventOccurredAt,
                    rentalId,
                    userId,
                    rideStartedAt,
                    rentStationId,
                    dueAt,
                    returnedAt,
                    returnStationId,
                    endReason,
                    lateReturn,
                    correction,
                    "EVENT",
                    null);
        }
    }
}
