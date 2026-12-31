package com.moduta.settlement.domain.collection;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.anomaly.AnomalyReason;
import com.moduta.settlement.domain.monthly.SettlementMonth;
import com.moduta.settlement.domain.refund.Refund;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

/**
 * 반영한 수납 항목 하나(ERD 3.3)
 *
 * @param refundedCardAmount 반영한 카드 취소액의 누계(원). 대기 환불은 넣지 않는다
 * @param refundedMileageAmount 반영한 마일리지 복구액의 누계(P). 대기 환불은 넣지 않는다
 */
public record CollectionItem(
        String paymentItemId,
        String paymentId,
        String tenantId,
        ItemType itemType,
        OffsetDateTime closedAt,
        SplitAmount amount,
        int refundedCardAmount,
        int refundedMileageAmount,
        RecordSource source) {

    public CollectionItem {
        // 컬럼과 같은 자리까지만 둔다. DB가 반올림하면 저장한 값과 비교가 어긋나고 달이 바뀔 수 있다
        closedAt = closedAt.truncatedTo(ChronoUnit.MICROS);
    }

    /** 아직 환불이 없는 수납을 만든다. */
    public static CollectionItem create(
            String paymentItemId,
            String paymentId,
            String tenantId,
            ItemType itemType,
            OffsetDateTime closedAt,
            SplitAmount amount,
            RecordSource source) {
        return new CollectionItem(paymentItemId, paymentId, tenantId, itemType, closedAt, amount, 0, 0, source);
    }

    public LocalDate settlementMonth() {
        return SettlementMonth.of(closedAt);
    }

    /** 같은 번호로 다시 받은 수납의 값이 같은지. 들어온 경로와 환불 누계는 보지 않는다. */
    public boolean hasSameContent(CollectionItem other) {
        return paymentId.equals(other.paymentId)
                && tenantId.equals(other.tenantId)
                && itemType == other.itemType
                && closedAt.isEqual(other.closedAt)
                && amount.equals(other.amount);
    }

    /** 이 수납에서 뺄 수 없는 환불이면 그 까닭을 준다(F-SET-05 2단계). */
    public Optional<AnomalyReason> findRefusal(Refund refund) {
        if (!paymentId.equals(refund.paymentId())
                || !tenantId.equals(refund.tenantId())
                || itemType != refund.itemType()) {
            return Optional.of(AnomalyReason.ORIGIN_MISMATCH);
        }
        if (refund.amount().card() > amount.card() - refundedCardAmount
                || refund.amount().mileage() > amount.mileage() - refundedMileageAmount) {
            return Optional.of(AnomalyReason.OVER_LIMIT);
        }
        return Optional.empty();
    }
}
