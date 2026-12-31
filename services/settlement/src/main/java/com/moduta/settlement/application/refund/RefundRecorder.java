package com.moduta.settlement.application.refund;

import com.moduta.settlement.application.anomaly.AnomalyRecorder;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.collection.CollectionItem;
import com.moduta.settlement.domain.collection.CollectionItemRepository;
import com.moduta.settlement.domain.monthly.MonthlyItemTotalRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.domain.refund.Refund;
import com.moduta.settlement.domain.refund.RefundItemRepository;
import java.util.Collection;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 원 수납이 있는 환불을 환불이 완료된 달의 합계와 원 수납의 누계에 반영한다. 바로 온 환불(F-SET-05)과 기다리던 환불(F-SET-04 4단계)이 함께 쓴다.
 *
 * <p>원 항목의 잠금을 잡은 트랜잭션에서 부른다({@link CollectionItemRepository#lockOrigins}).
 */
@Component
@RequiredArgsConstructor
public class RefundRecorder {

    private final MonthlySettlementRepository months;
    private final MonthlyItemTotalRepository itemTotals;
    private final CollectionItemRepository collections;
    private final RefundItemRepository refunds;
    private final PendingRefundRepository pendingRefunds;
    private final AnomalyRecorder anomalies;

    /**
     * 처음 온 환불을 반영한다. 원 수납에서 뺄 수 없거나 이미 확정한 달이면 격리한다.
     *
     * @return 반영했으면 true
     */
    public boolean record(Refund refund, CollectionItem origin) {
        Optional<AnomalyReason> refusal = origin.findRefusal(refund);
        if (refusal.isPresent()) {
            anomalies.isolate(ReflectRefundCommand.from(refund), refusal.get());
            return false;
        }
        months.createIfAbsent(refund.tenantId(), refund.settlementMonth());
        if (months.addRefundIfNotClosed(refund.tenantId(), refund.settlementMonth(), refund.amount()) == 0) {
            anomalies.isolate(ReflectRefundCommand.from(refund), AnomalyReason.CLOSED_MONTH);
            return false;
        }
        save(refund, false);
        return true;
    }

    /** 이 항목들을 기다리던 환불을 꺼내 한 번만 반영한다. 원 수납에서 뺄 수 없으면 대기에서 지우고 격리한다. 원 수납이 아직 없으면 그대로 둔다. */
    public void recordWaiting(Collection<String> paymentItemIds) {
        for (Refund refund : pendingRefunds.findWaitingFor(paymentItemIds)) {
            // 앞의 환불이 누계를 바꾸므로 환불마다 다시 읽는다
            collections.find(refund.paymentItemId()).ifPresent(origin -> release(refund, origin));
        }
    }

    private void release(Refund refund, CollectionItem origin) {
        requireChanged(pendingRefunds.delete(refund.refundId()), refund);
        Optional<AnomalyReason> refusal = origin.findRefusal(refund);
        if (refusal.isPresent()) {
            requireChanged(months.removePendingIfNotClosed(refund.tenantId(), refund.settlementMonth()), refund);
            anomalies.isolate(ReflectRefundCommand.from(refund), refusal.get());
            return;
        }
        requireChanged(
                months.addWaitingRefundIfNotClosed(refund.tenantId(), refund.settlementMonth(), refund.amount()),
                refund);
        save(refund, true);
    }

    private void save(Refund refund, boolean wasPending) {
        requireChanged(collections.addRefundIfWithinLimit(refund.paymentItemId(), refund.amount()), refund);
        refunds.insert(refund, wasPending);
        itemTotals.addRefund(refund.tenantId(), refund.settlementMonth(), refund.itemType(), refund.amount());
    }

    /** 잠그고 확인한 뒤라 늘 바뀐다. 바뀌지 않으면 일부만 저장되지 않게 되돌리고 다시 처리하게 한다. */
    private static void requireChanged(int changed, Refund refund) {
        if (changed != 1) {
            throw new IllegalStateException("확인한 뒤에 저장한 값이 바뀌어 환불을 반영하지 못했습니다: " + refund.refundId());
        }
    }
}
