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
    private static final int MAX_BACKFILL_DAYS = 30;
    private static final Duration RETRY_DELAY = Duration.ofMinutes(5);
    private static final Duration DELAY_ALERT_THRESHOLD = Duration.ofHours(1);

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
                // 03:00 실행을 놓친 날도 빠지지 않도록 마지막 대조일 다음 날부터 전날까지 모두 등록한다
                LocalDate startDate = repository
                        .findMaxRefundReconcileDate(tenantId)
                        .map(last -> last.plusDays(1))
                        .orElse(yesterdayKst);
                LocalDate floorDate = yesterdayKst.minusDays(MAX_BACKFILL_DAYS - 1L);
                if (startDate.isBefore(floorDate)) {
                    startDate = floorDate;
                }
                for (LocalDate d = startDate; !d.isAfter(yesterdayKst); d = d.plusDays(1)) {
                    repository.upsertRefundReconcilePendingIfAbsent(tenantId, d);
                }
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
                // D-MIL-48: 1시간 경과 PENDING 건은 이번 회차가 성공하거나 중간 예외가 나도 경보가 누락되지 않게 먼저 점검한다
                publishDelayAlertIfDue(row.tenantId(), row.targetDate());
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
            scheduleRetry(tenantId, targetDate, 0);
            return false;
        }
        DailyRefundSummary paymentSummary = summaryOpt.get();
        LocalRefundSummary localBefore = repository.summarizeLocalRefunds(tenantId, dayStart, nextDayStart);

        if (matches(paymentSummary, localBefore)) {
            transactionTemplate.executeWithoutResult(status -> {
                Instant completedAt = databaseTime.now();
                publishDelayAlertIfDueInTx(tenantId, targetDate, completedAt);
                repository.markRefundReconcileDone(
                        tenantId,
                        targetDate,
                        paymentSummary.refundCount(),
                        paymentSummary.mileageRestoreAmountTotal(),
                        localBefore.refundCount(),
                        localBefore.restoreSum(),
                        0,
                        completedAt);
            });
            return true;
        }

        // 2. 합계가 다르면 트랜잭션 밖에서 API-PAY-14 목록을 커서로 이어 받아 누락분 보충
        int filled = 0;
        boolean amountConflict = false;
        boolean reachedEnd = false;
        String cursor = null;
        for (int pageIndex = 0; pageIndex < MAX_PAGES; pageIndex++) {
            Optional<DailyRefundPage> pageOpt = paymentPort.fetchDailyRefunds(tenantId, targetDate, cursor, PAGE_SIZE);
            if (pageOpt.isEmpty()) {
                scheduleRetry(tenantId, targetDate, filled);
                return false;
            }
            DailyRefundPage page = pageOpt.get();
            for (DailyRefundItem item : page.items()) {
                try {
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
                } catch (RestoreRefundMileage.PaymentUseNotConfirmedException e) {
                    // 원 결제 USE 원장 미확정 건은 일시적 지연이므로 보충 건수를 보존하고 재시도 예약한다
                    log.warn(
                            "F-MIL-11 환불 보충 보류(USE 미확정) paymentId={} refundReasonId={}",
                            item.paymentId(),
                            item.refundReasonId());
                    scheduleRetry(tenantId, targetDate, filled);
                    return false;
                }
            }
            String nextCursor = page.nextCursor();
            if (nextCursor == null) {
                reachedEnd = true;
                break;
            }
            if (nextCursor.equals(cursor)) {
                // 반복 커서는 조회 오류로 간주해 MISMATCH로 종결하지 않고 재시도한다
                log.warn(
                        "F-MIL-11 API-PAY-14 반복 커서 감지 tenantId={} date={} cursor={}", tenantId, targetDate, nextCursor);
                scheduleRetry(tenantId, targetDate, filled);
                return false;
            }
            cursor = nextCursor;
        }
        if (!reachedEnd) {
            // MAX_PAGES 도달로 목록을 끝까지 받지 못한 경우 MISMATCH로 종결하지 않고 재시도한다
            log.warn("F-MIL-11 API-PAY-14 페이지 한도({}) 도달 tenantId={} date={}", MAX_PAGES, tenantId, targetDate);
            scheduleRetry(tenantId, targetDate, filled);
            return false;
        }

        // 3. 정상적으로 마지막 페이지를 확인한 뒤 합계 비교
        LocalRefundSummary localAfter = repository.summarizeLocalRefunds(tenantId, dayStart, nextDayStart);
        final int filledFinal = filled;
        if (!amountConflict && matches(paymentSummary, localAfter)) {
            transactionTemplate.executeWithoutResult(status -> {
                Instant completedAt = databaseTime.now();
                publishDelayAlertIfDueInTx(tenantId, targetDate, completedAt);
                repository.markRefundReconcileDone(
                        tenantId,
                        targetDate,
                        paymentSummary.refundCount(),
                        paymentSummary.mileageRestoreAmountTotal(),
                        localAfter.refundCount(),
                        localAfter.restoreSum(),
                        filledFinal,
                        completedAt);
            });
            return true;
        }

        // E2: 채운 뒤에도 차이가 있거나 금액 충돌이면 MISMATCH 전환 + EV-COM-01 1회 발행
        transactionTemplate.executeWithoutResult(status -> {
            Instant alertAt = databaseTime.now();
            publishDelayAlertIfDueInTx(tenantId, targetDate, alertAt);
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

    private void publishDelayAlertIfDue(String tenantId, LocalDate targetDate) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = databaseTime.now();
            publishDelayAlertIfDueInTx(tenantId, targetDate, now);
        });
    }

    private void scheduleRetry(String tenantId, LocalDate targetDate, int filledDelta) {
        transactionTemplate.executeWithoutResult(status -> {
            Instant now = databaseTime.now();
            repository.scheduleRefundReconcileRetry(tenantId, targetDate, filledDelta, now.plus(RETRY_DELAY));
            publishDelayAlertIfDueInTx(tenantId, targetDate, now);
        });
    }

    private void publishDelayAlertIfDueInTx(String tenantId, LocalDate targetDate, Instant now) {
        repository
                .markRefundReconcileDelayAlertedIfDue(tenantId, targetDate, now.minus(DELAY_ALERT_THRESHOLD), now)
                .ifPresent(createdAt -> {
                    long delayedMinutes = Math.max(
                            DELAY_ALERT_THRESHOLD.toMinutes(),
                            Duration.between(createdAt, now).toMinutes());
                    MileageAlertEvents.publishRefundReconcileDelayed(outbox, tenantId, targetDate, delayedMinutes, now);
                });
    }

    private static boolean matches(DailyRefundSummary payment, LocalRefundSummary local) {
        return payment.refundCount() == local.refundCount()
                && payment.mileageRestoreAmountTotal() == local.restoreSum();
    }
}
