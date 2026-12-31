package com.moduta.settlement.domain.refund;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.monthly.SettlementMonth;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 완료된 환불 하나. 반영한 환불(ERD 3.4)과 원 수납을 기다리는 대기 환불(ERD 3.5)이 같은 값을 가진다.
 *
 * @param paymentItemId 원 수납 항목의 번호
 * @param paymentId 원 결제의 번호
 */
public record Refund(
        String refundId,
        String paymentItemId,
        String paymentId,
        String tenantId,
        ItemType itemType,
        OffsetDateTime completedAt,
        SplitAmount amount,
        RecordSource source) {

    public Refund {
        // 컬럼과 같은 자리까지만 둔다. DB가 반올림하면 저장한 값과 비교가 어긋나고 달이 바뀔 수 있다
        completedAt = completedAt.truncatedTo(ChronoUnit.MICROS);
    }

    public LocalDate settlementMonth() {
        return SettlementMonth.of(completedAt);
    }

    /** 같은 번호로 다시 받은 환불의 값이 같은지. 들어온 경로는 달라도 된다. */
    public boolean hasSameContent(Refund other) {
        return paymentItemId.equals(other.paymentItemId)
                && paymentId.equals(other.paymentId)
                && tenantId.equals(other.tenantId)
                && itemType == other.itemType
                && completedAt.isEqual(other.completedAt)
                && amount.equals(other.amount);
    }
}
