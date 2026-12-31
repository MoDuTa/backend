package com.moduta.settlement.application.collection;

import com.moduta.common.core.log.LogContext;
import com.moduta.settlement.application.anomaly.AnomalyRecorder;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.refund.RefundRecorder;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.collection.CollectionItem;
import com.moduta.settlement.domain.collection.CollectionItemRepository;
import com.moduta.settlement.domain.monthly.MonthlyItemTotalRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-SET-04 수납 반영. 성공한 결제를 항목마다 한 번 결제가 끝난 달에 더하고, 그 항목들을 기다리던 환불을 이어서 뺀다.
 *
 * <p>결제 하나를 한 트랜잭션으로 저장한다(D-SET-22). 반영할 수 없는 항목은 거절하지 않고 이상 건으로 남기며 나머지 항목은 반영한다.
 */
@Service
@RequiredArgsConstructor
public class ReflectCollection {

    private final CollectionItemRepository collections;
    private final MonthlySettlementRepository months;
    private final MonthlyItemTotalRepository itemTotals;
    private final RefundRecorder refunds;
    private final AnomalyRecorder anomalies;

    /**
     * 결제 하나의 항목을 모두 반영한다.
     *
     * @return 새로 저장한 항목 수. 이미 있던 항목과 격리한 항목은 세지 않는다.
     */
    @Transactional
    public int execute(ReflectCollectionCommand payment) {
        LogContext.businessId(payment.getPaymentId());
        List<String> paymentItemIds = payment.getItems().stream()
                .map(ReflectCollectionCommand.Item::paymentItemId)
                .toList();
        collections.lockOrigins(paymentItemIds);
        int saved = 0;
        for (ReflectCollectionCommand.Item item : payment.getItems()) {
            if (reflect(payment, item)) {
                saved++;
            }
        }
        refunds.recordWaiting(paymentItemIds);
        return saved;
    }

    private boolean reflect(ReflectCollectionCommand payment, ReflectCollectionCommand.Item item) {
        Optional<SplitAmount> amount = SplitAmount.of(item.amount(), item.cardAmount(), item.mileageAmount());
        if (amount.isEmpty()) {
            anomalies.isolate(payment, item, AnomalyReason.INVALID_AMOUNT);
            return false;
        }
        CollectionItem collection = CollectionItem.create(
                item.paymentItemId(),
                payment.getPaymentId(),
                payment.getTenantId(),
                item.itemType(),
                payment.getClosedAt(),
                amount.get(),
                payment.getSource());
        Optional<CollectionItem> saved = collections.find(collection.paymentItemId());
        if (saved.isPresent()) {
            if (!saved.get().hasSameContent(collection)) {
                anomalies.isolate(payment, item, AnomalyReason.VALUE_MISMATCH);
            }
            return false;
        }
        months.createIfAbsent(collection.tenantId(), collection.settlementMonth());
        if (months.addCollectionIfNotClosed(collection.tenantId(), collection.settlementMonth(), collection.amount())
                == 0) {
            anomalies.isolate(payment, item, AnomalyReason.CLOSED_MONTH);
            return false;
        }
        collections.insert(collection);
        itemTotals.addCollection(
                collection.tenantId(), collection.settlementMonth(), collection.itemType(), collection.amount());
        return true;
    }
}
