package com.moduta.settlement.application.refund;

import com.moduta.common.core.log.LogContext;
import com.moduta.settlement.application.anomaly.AnomalyRecorder;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.collection.CollectionItem;
import com.moduta.settlement.domain.collection.CollectionItemRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.domain.refund.Refund;
import com.moduta.settlement.domain.refund.RefundItemRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SET-05 환불 반영. 완료된 환불을 원 수납 항목과 연결해 환불이 완료된 달에서 한 번 뺀다.
 *
 * <p>원 수납이 아직 없으면 대기 환불로 두고 합계에 넣지 않는다. 반영할 수 없는 환불은 거절하지 않고 이상 건으로 남긴다.
 */
@Service
@RequiredArgsConstructor
public class ReflectRefund {

    private final CollectionItemRepository collections;
    private final RefundItemRepository refunds;
    private final PendingRefundRepository pendingRefunds;
    private final MonthlySettlementRepository months;
    private final RefundRecorder recorder;
    private final AnomalyRecorder anomalies;

    @Transactional
    public void execute(ReflectRefundCommand command) {
        LogContext.businessId(command.getRefundId());
        collections.lockOrigins(List.of(command.getPaymentItemId()));
        Optional<SplitAmount> amount =
                SplitAmount.of(command.getAmount(), command.getCardCancelAmount(), command.getMileageRestoreAmount());
        if (amount.isEmpty()) {
            anomalies.isolate(command, AnomalyReason.INVALID_AMOUNT);
            return;
        }
        Refund refund = new Refund(
                command.getRefundId(),
                command.getPaymentItemId(),
                command.getPaymentId(),
                command.getTenantId(),
                command.getItemType(),
                command.getCompletedAt(),
                amount.get(),
                command.getSource());
        Optional<Refund> saved = refunds.find(refund.refundId()).or(() -> pendingRefunds.find(refund.refundId()));
        if (saved.isPresent()) {
            if (!saved.get().hasSameContent(refund)) {
                anomalies.isolate(command, AnomalyReason.VALUE_MISMATCH);
            }
            return;
        }
        Optional<CollectionItem> origin = collections.find(refund.paymentItemId());
        if (origin.isPresent()) {
            recorder.record(refund, origin.get());
        } else {
            keepWaiting(command, refund);
        }
    }

    /** 합계는 두고 환불이 완료된 달의 대기 건수만 올린다(D-SET-14). */
    private void keepWaiting(ReflectRefundCommand command, Refund refund) {
        months.createIfAbsent(refund.tenantId(), refund.settlementMonth());
        if (months.addPendingIfNotClosed(refund.tenantId(), refund.settlementMonth()) == 0) {
            anomalies.isolate(command, AnomalyReason.CLOSED_MONTH);
            return;
        }
        pendingRefunds.insert(refund);
    }
}
