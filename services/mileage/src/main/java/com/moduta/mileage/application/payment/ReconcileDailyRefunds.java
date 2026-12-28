package com.moduta.mileage.application.payment;

import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.budget.MileageAlertEvents;
import com.moduta.mileage.application.payment.RestoreRefundMileage.Outcome;
import com.moduta.mileage.application.port.PaymentPort;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundItem;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundPage;
import com.moduta.mileage.application.port.PaymentPort.DailyRefundSummary;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.LocalRefundSummary;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.PendingRefundReconcileRow;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-11 환불 복구 대조.
 *
 * <p>매일 03:00 KST에 전날(및 이전 미종결 PENDING 날짜)을 지자체별로 API-PAY-13 합계 조회 후 비교하고,
 * 차이가 있으면 API-PAY-14 목록으로 빠진 환불을 채운다. 채운 뒤에도 건수·합계가 다르거나 동일 refundReasonId 금액이 충돌하면
 * MISMATCH로 전환하고 EV-COM-01(MIL_REFUND_MISMATCH)을 1회 발행한다.
 */
@Service
public class ReconcileDailyRefunds {

    private static final Logger log = LoggerFactory.getLogger(ReconcileDailyRefunds.class);
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final int PAGE_SIZE = 1000;
    private static final int MAX_PAGES = 1000;
    private static final Duration RETRY_DELAY = Duration.ofMinutes(5);

    private final TenantSnapshotRepository snapshotRepository;
    private final PaymentHoldRepository repository;
    private final PaymentPort paymentPort;
    private final RestoreRefundMileage restoreRefundMileage;
    private final Outbox outbox;
    private final TransactionTemplate transactionTemplate;
    private final DatabaseTime databaseTime;
    private final List<String> configuredTenants;

    public ReconcileDailyRefunds(
            TenantSnapshotRepository snapshotRepository,
            PaymentHoldRepository repository,
            PaymentPort paymentPort,
            RestoreRefundMileage restoreRefundMileage,
            Outbox outbox,
            TransactionTemplate transactionTemplate,
            DatabaseTime databaseTime,
            @Value("${moduta.tenants:}") List<String> configuredTenants) {
        this.snapshotRepository = snapshotRepository;
        this.repository = repository;
        this.paymentPort = paymentPort;
        this.restoreRefundMileage = restoreRefundMileage;
        this.outbox = outbox;
        this.transactionTemplate = transactionTemplate;
        this.databaseTime = databaseTime;
        this.configuredTenants = List.copyOf(configuredTenants);
    }

    /** 전날 대상 행을 등록하고 실행 가능한 PENDING 대조 건을 모두 처리해 완료(DONE)된 건수를 돌려준다. */
    public int execute() {
        Instant now = databaseTime.now();
        LocalDate yesterdayKst = now.atOffset(KST).toLocalDate().minusDays(1);

        Set<String> tenantIds = new LinkedHashSet<>(snapshotRepository.findAllTenantIds());
        for (String configured : configuredTenants) {
            if (configured != null && !configured.isBlank()) {
                tenantIds.add(configured.strip());
            }
        }
        transactionTemplate.executeWithoutResult(status -> {
            for (String tenantId : tenantIds) {
                repository.upsertRefundReconcilePendingIfAbsent(tenantId, yesterdayKst);
            }
        });

        return processPendingRows(now);
    }

    /** F-MIL-11 E1: 무응답으로 retry_at이 예약된 기존 PENDING 건만 재시도한다(03:00 이전 신규 날짜 미등록). */
    public int retryPending() {
        return processPendingRows(databaseTime.now());
    }

    private int processPendingRows(Instant now) {
        List<PendingRefundReconcileRow> pendingRows = repository.findPendingRefundReconciles(now);
        int doneCount = 0;
        for (PendingRefundReconcileRow row : pendingRows) {
            try {
                if (reconcileOne(row.tenantId(), row.targetDate())) {
                    doneCount++;
                }
            } catch (RuntimeException e) {
                log.warn(
                        "F-MIL-11 환불 복구 대조 실패 tenantId={} date={}: {}",
                        row.tenantId(),
                        row.targetDate(),
                        e.getMessage());
            }
        }
        return doneCount;
    }

    private boolean reconcileOne(String tenantId, LocalDate targetDate) {
        Instant dayStart = targetDate.atStartOfDay().atOffset(KST).toInstant();
        Instant nextDayStart =
                targetDate.plusDays(1).atStartOfDay().atOffset(KST).toInstant();

        // 1. 트랜잭션 밖에서 API-PAY-13 하루 환불 합계 조회
        Optional<DailyRefundSummary> summaryOpt = paymentPort.fetchDailyRefundSummary(tenantId, targetDate);
        if (summaryOpt.isEmpty()) {
            scheduleRetry(tenantId, targetDate);
            return false;
        }
        DailyRefundSummary paymentSummary = summaryOpt.get();
        LocalRefundSummary localBefore = repository.summarizeLocalRefunds(tenantId, dayStart, nextDayStart);

        if (matches(paymentSummary, localBefore)) {
            transactionTemplate.executeWithoutResult(status -> repository.markRefundReconcileDone(
                    tenantId,
                    targetDate,
                    paymentSummary.refundCount(),
                    paymentSummary.mileageRestoreAmountTotal(),
                    localBefore.refundCount(),
                    localBefore.restoreSum(),
                    0,
                    databaseTime.now()));
            return true;
        }

        // 2. 합계가 다르면 트랜잭션 밖에서 API-PAY-14 목록을 커서로 이어 받아 누락분 보충
        int filled = 0;
        boolean amountConflict = false;
        String cursor = null;
        for (int pageIndex = 0; pageIndex < MAX_PAGES; pageIndex++) {
            Optional<DailyRefundPage> pageOpt = paymentPort.fetchDailyRefunds(tenantId, targetDate, cursor, PAGE_SIZE);
            if (pageOpt.isEmpty()) {
                scheduleRetry(tenantId, targetDate);
                return false;
            }
            DailyRefundPage page = pageOpt.get();
            for (DailyRefundItem item : page.items()) {
                Outcome outcome = restoreRefundMileage.execute(new RestoreRefundMileage.Command(
                        item.paymentId(),
                        item.refundReasonId(),
                        item.userId(),
                        item.tenantId(),
                        item.mileageRestoreAmount(),
                        item.completedAt()));
                if (outcome == Outcome.APPLIED) {
                    filled++;
                } else if (outcome == Outcome.AMOUNT_CONFLICT) {
                    amountConflict = true;
                }
            }
            String nextCursor = page.nextCursor();
            if (nextCursor == null || nextCursor.equals(cursor)) {
                break;
            }
            cursor = nextCursor;
        }

        // 3. 보충 후 다시 합계 비교
        LocalRefundSummary localAfter = repository.summarizeLocalRefunds(tenantId, dayStart, nextDayStart);
        final int filledFinal = filled;
        if (!amountConflict && matches(paymentSummary, localAfter)) {
            transactionTemplate.executeWithoutResult(status -> repository.markRefundReconcileDone(
                    tenantId,
                    targetDate,
                    paymentSummary.refundCount(),
                    paymentSummary.mileageRestoreAmountTotal(),
                    localAfter.refundCount(),
                    localAfter.restoreSum(),
                    filledFinal,
                    databaseTime.now()));
            return true;
        }

        // E2: 채운 뒤에도 차이가 있거나 금액 충돌이면 MISMATCH 전환 + EV-COM-01 1회 발행
        transactionTemplate.executeWithoutResult(status -> {
            Instant alertAt = databaseTime.now();
            boolean transitioned = repository.markRefundReconcileMismatchIfPending(
                    tenantId,
                    targetDate,
                    paymentSummary.refundCount(),
                    paymentSummary.mileageRestoreAmountTotal(),
                    localAfter.refundCount(),
                    localAfter.restoreSum(),
                    filledFinal,
                    alertAt);
            if (transitioned) {
                MileageAlertEvents.publishRefundMismatch(
                        outbox,
                        tenantId,
                        targetDate,
                        paymentSummary.refundCount(),
                        paymentSummary.mileageRestoreAmountTotal(),
                        localAfter.refundCount(),
                        localAfter.restoreSum(),
                        alertAt);
            }
        });
        return false;
    }

    private void scheduleRetry(String tenantId, LocalDate targetDate) {
        transactionTemplate.executeWithoutResult(status -> repository.scheduleRefundReconcileRetry(
                tenantId, targetDate, databaseTime.now().plus(RETRY_DELAY)));
    }

    private static boolean matches(DailyRefundSummary payment, LocalRefundSummary local) {
        return payment.refundCount() == local.refundCount()
                && payment.mileageRestoreAmountTotal() == local.restoreSum();
    }
}
