package com.moduta.settlement.application.refund.dto;

import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.RecordSource;
import com.moduta.settlement.domain.SplitAmount;
import com.moduta.settlement.domain.refund.Refund;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SET-05 환불 반영. 완료된 환불 하나이고 금액은 받은 그대로다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReflectRefundCommand {
    private final String refundId;

    /** 원 결제의 번호 */
    private final String paymentId;

    /** 원 수납 항목의 번호 */
    private final String paymentItemId;

    private final String tenantId;
    private final ItemType itemType;

    /** 환불 금액(원) */
    private final @Nullable Integer amount;

    /** 카드 취소액(원) */
    private final @Nullable Integer cardCancelAmount;

    /** 마일리지 복구액(P) */
    private final @Nullable Integer mileageRestoreAmount;

    /** payment가 환불을 완료한 시각. 정산월을 정한다 */
    private final OffsetDateTime completedAt;

    private final RecordSource source;

    /** 확인을 마친 금액으로 환불을 만든다. */
    public Refund toRefund(SplitAmount confirmed) {
        return new Refund(refundId, paymentItemId, paymentId, tenantId, itemType, completedAt, confirmed, source);
    }

    /** 저장해 둔 대기 환불을 처음 받은 모양으로 되돌린다. */
    public static ReflectRefundCommand from(Refund refund) {
        return builder()
                .refundId(refund.refundId())
                .paymentId(refund.paymentId())
                .paymentItemId(refund.paymentItemId())
                .tenantId(refund.tenantId())
                .itemType(refund.itemType())
                .amount(refund.amount().total())
                .cardCancelAmount(refund.amount().card())
                .mileageRestoreAmount(refund.amount().mileage())
                .completedAt(refund.completedAt())
                .source(refund.source())
                .build();
    }
}
