package com.moduta.settlement.application.closing;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.application.port.PaymentPort;
import com.moduta.settlement.domain.monthly.HoldDetail;
import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.MonthlySettlement;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import com.moduta.settlement.domain.reconciliation.ReconciliationOutcome;
import com.moduta.settlement.domain.reconciliation.ReconciliationResult;
import com.moduta.settlement.domain.reconciliation.ReconciliationResultRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-SET-03 2~6단계. 지자체·정산월 하나를 payment와 비교해 확정하거나 보류하고 결과를 남긴다. payment는 트랜잭션 밖에서 부른다. */
@Slf4j
@Component
@RequiredArgsConstructor
class MonthCloser {

    private final PaymentPort payment;
    private final MissingRecordFiller filler;
    private final MonthlySettlementRepository months;
    private final PendingRefundRepository pendingRefunds;
    private final ReconciliationResultRepository results;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transaction;

    /** payment에 물어 비교한다. 답을 받지 못하면 상태를 바꾸지 않고 {@code PaymentUnansweredException}을 그대로 던진다. */
    void compare(ClosingTarget target) {
        target.addComparisons(1);
        MonthlyTotals paymentTotals = payment.getTotals(target.getTenantId(), target.getMonth());
        MonthlySettlement own = read(target);
        if (own.status() == SettlementStatus.CLOSED) {
            addFilledCounts(target);
            return;
        }
        List<HoldDetail.Item> found = List.of();
        if (!isClosable(own, paymentTotals)) {
            found = filler.fill(target);
            paymentTotals = payment.getTotals(target.getTenantId(), target.getMonth());
            own = read(target);
        }
        if (isClosable(own, paymentTotals)) {
            close(target, own, paymentTotals);
        } else {
            hold(target, own, paymentTotals, found);
        }
    }

    /** 끝내 답을 받지 못한 지자체를 보류한다(E1). 이미 확정했으면 그대로 둔다. */
    void holdUnanswered(ClosingTarget target, HoldReason reason) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime now = now();
            if (months.holdIfNotClosed(target.getTenantId(), target.getMonth(), reason, null, now) == 1) {
                results.save(result(target, ReconciliationOutcome.HOLD, now)
                        .holdReason(reason)
                        .build());
                log.warn(
                        "payment의 답을 받지 못해 월 정산을 보류했습니다. 지자체 {}, 정산월 {}, 까닭 {}",
                        target.getTenantId(),
                        target.getMonth(),
                        reason);
            } else {
                addFilledCounts(target);
            }
        });
    }

    private MonthlySettlement read(ClosingTarget target) {
        return months.find(target.getTenantId(), target.getMonth()).orElseThrow();
    }

    private static boolean isClosable(MonthlySettlement own, MonthlyTotals paymentTotals) {
        return own.totals().equals(paymentTotals) && own.pendingRefundCount() == 0;
    }

    private void close(ClosingTarget target, MonthlySettlement own, MonthlyTotals paymentTotals) {
        transaction.executeWithoutResult(status -> {
            OffsetDateTime now = now();
            if (months.markComparedIfNotClosed(target.getTenantId(), target.getMonth(), now) == 0) {
                addFilledCounts(target);
                return;
            }
            // 비교한 뒤에 수납이나 환불이 들어왔으면 다음 날 다시 비교한다
            boolean isClosed = months.closeIfUnchanged(own, now) == 1;
            results.save(result(target, isClosed ? ReconciliationOutcome.CLOSED : ReconciliationOutcome.DEFERRED, now)
                    .paymentTotals(paymentTotals)
                    .build());
        });
    }

    private void hold(
            ClosingTarget target, MonthlySettlement own, MonthlyTotals paymentTotals, List<HoldDetail.Item> found) {
        HoldReason reason = findReason(target, own, paymentTotals);
        HoldDetail detail = HoldDetail.of(own.totals().differencesFrom(paymentTotals), found);
        transaction.executeWithoutResult(status -> {
            OffsetDateTime now = now();
            if (months.markComparedIfNotClosed(target.getTenantId(), target.getMonth(), now) == 0) {
                addFilledCounts(target);
                return;
            }
            months.holdIfNotClosed(target.getTenantId(), target.getMonth(), reason, detail, now);
            results.save(result(target, ReconciliationOutcome.HOLD, now)
                    .holdReason(reason)
                    .paymentTotals(paymentTotals)
                    .build());
            log.warn(
                    "payment와 맞지 않아 월 정산을 보류했습니다. 지자체 {}, 정산월 {}, 까닭 {}, 다른 합계 {}개, 확인할 항목 {}개",
                    target.getTenantId(),
                    target.getMonth(),
                    reason,
                    detail.differences().size(),
                    detail.items().size());
        });
    }

    /** payment는 대기 환불도 완료된 환불로 센다. 그것만 더해 같아지면 원 수납을 찾지 못한 것이 까닭이다(D-SET-23). */
    private HoldReason findReason(ClosingTarget target, MonthlySettlement own, MonthlyTotals paymentTotals) {
        if (own.pendingRefundCount() == 0) {
            return HoldReason.MISMATCH;
        }
        MonthlyTotals withPending = own.totals().plus(pendingRefunds.sum(target.getTenantId(), target.getMonth()));
        return own.totals().equals(paymentTotals) || withPending.equals(paymentTotals)
                ? HoldReason.PENDING_REFUND
                : HoldReason.MISMATCH;
    }

    /** 다른 pod가 먼저 확정했으면 그 결과는 두고 여기서 채운 건수만 더한다. */
    private void addFilledCounts(ClosingTarget target) {
        results.addFilledCounts(
                target.getTenantId(),
                target.getMonth(),
                target.getRunDate(),
                target.getFilledCollectCount(),
                target.getFilledRefundCount());
    }

    private static ReconciliationResult.ReconciliationResultBuilder result(
            ClosingTarget target, ReconciliationOutcome outcome, OffsetDateTime now) {
        return ReconciliationResult.builder()
                .tenantId(target.getTenantId())
                .settlementMonth(target.getMonth())
                .runDate(target.getRunDate())
                .outcome(outcome)
                .compareCount(target.getCompareCount())
                .filledCollectCount(target.getFilledCollectCount())
                .filledRefundCount(target.getFilledRefundCount())
                .comparedAt(now);
    }

    private OffsetDateTime now() {
        return databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
