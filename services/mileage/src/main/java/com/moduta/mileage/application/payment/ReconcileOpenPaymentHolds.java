package com.moduta.mileage.application.payment;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.port.PaymentPort;
import com.moduta.mileage.application.port.PaymentPort.PaymentStatusItem;
import com.moduta.mileage.domain.payment.PaymentHoldRepository;
import com.moduta.mileage.domain.payment.PaymentHoldRepository.DueHoldRow;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-08 미종결 결제 보류 자동 대사.
 *
 * <p>보류 후 5분이 지난 미종결 건을 지자체별로 번갈아 최대 100건 골라 트랜잭션 밖에서 API-PAY-09로 조회하고,
 * 종결된 건은 확정/해제하며 미종결(PENDING·APPROVING) 건은 1분 → 5분 → 10분(이후 10분마다) 백오프로 다음 확인 시각을 미룬다.
 */
@Service
@RequiredArgsConstructor
public class ReconcileOpenPaymentHolds {

    private static final Logger log = LoggerFactory.getLogger(ReconcileOpenPaymentHolds.class);
    private static final int BATCH_LIMIT = 100;

    private final PaymentHoldRepository repository;
    private final PaymentPort paymentPort;
    private final ClosePaymentMileage closePaymentMileage;
    private final TransactionTemplate transactionTemplate;
    private final DatabaseTime databaseTime;

    /** 대사 대상 건수를 처리하고 실제 반영(종결 또는 백오프 갱신)한 건수를 돌려준다. */
    public int execute() {
        Instant now = databaseTime.now();
        List<DueHoldRow> dueHolds = repository.findDueHeldPaymentsRoundRobin(now, BATCH_LIMIT);
        if (dueHolds.isEmpty()) {
            return 0;
        }

        List<String> paymentIds = dueHolds.stream().map(DueHoldRow::paymentId).toList();
        // 트랜잭션 밖에서 payment API-PAY-09 일괄 조회
        Optional<List<PaymentStatusItem>> queriedOpt = paymentPort.queryPaymentStatuses(paymentIds);
        if (queriedOpt.isEmpty()) {
            // E1: 무응답·503 시 보류 상태를 유지하고 백오프(1→5→10분)로 다음 확인 시각을 미룬다
            Instant retryBase = databaseTime.now();
            transactionTemplate.executeWithoutResult(tx -> {
                for (DueHoldRow due : dueHolds) {
                    repository.bumpNextCheck(
                            due.paymentId(),
                            due.requestSeq(),
                            due.checkCount(),
                            retryBase.plus(backoffDelay(due.checkCount())));
                }
            });
            return 0;
        }

        Map<String, PaymentStatusItem> byPaymentId = new LinkedHashMap<>();
        for (PaymentStatusItem item : queriedOpt.get()) {
            byPaymentId.put(item.paymentId(), item);
        }

        int processed = 0;
        for (DueHoldRow due : dueHolds) {
            PaymentStatusItem statusItem = byPaymentId.get(due.paymentId());
            if (statusItem == null) {
                // 응답 누락 건도 백오프를 적용해 다음 100건 조회 용량을 독점하지 않도록 한다
                bumpHoldBackoffSafely(due);
                continue;
            }
            try {
                if (!statusItem.found()) {
                    closePaymentMileage.execute(new ClosePaymentMileage.Command(
                            due.paymentId(),
                            due.userId(),
                            due.tenantId(),
                            "NOT_FOUND",
                            databaseTime.now(),
                            null,
                            "RECONCILE"));
                    processed++;
                    continue;
                }
                String status = statusItem.status();
                if (status == null || "PENDING".equals(status) || "APPROVING".equals(status)) {
                    Instant nextCheckAt = databaseTime.now().plus(backoffDelay(due.checkCount()));
                    transactionTemplate.executeWithoutResult(tx ->
                            repository.bumpNextCheck(due.paymentId(), due.requestSeq(), due.checkCount(), nextCheckAt));
                    processed++;
                    continue;
                }
                closePaymentMileage.execute(new ClosePaymentMileage.Command(
                        due.paymentId(),
                        due.userId(),
                        due.tenantId(),
                        status,
                        statusItem.closedAt() != null ? statusItem.closedAt() : databaseTime.now(),
                        statusItem.mileageLastSeq(),
                        "RECONCILE"));
                processed++;
            } catch (RuntimeException e) {
                log.warn("F-MIL-08 미종결 결제 보류 대사 반영 실패 paymentId={}: {}", due.paymentId(), e.getMessage());
                bumpHoldBackoffSafely(due);
            }
        }
        return processed;
    }

    private void bumpHoldBackoffSafely(DueHoldRow due) {
        try {
            Instant nextCheckAt = databaseTime.now().plus(backoffDelay(due.checkCount()));
            transactionTemplate.executeWithoutResult(
                    tx -> repository.bumpNextCheck(due.paymentId(), due.requestSeq(), due.checkCount(), nextCheckAt));
        } catch (RuntimeException e) {
            log.warn("F-MIL-08 보류 백오프 예약 실패 paymentId={}: {}", due.paymentId(), e.getMessage());
        }
    }

    /** F-MIL-08 3단계 백오프: 1회차 1분 → 2회차 5분 → 3회차 이후 10분. */
    static Duration backoffDelay(int currentCheckCount) {
        return switch (currentCheckCount) {
            case 0 -> Duration.ofMinutes(1);
            case 1 -> Duration.ofMinutes(5);
            default -> Duration.ofMinutes(10);
        };
    }
}
