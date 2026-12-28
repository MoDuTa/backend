package com.moduta.payment.domain.payment;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 결제 안의 이용권 하나 또는 미납 하나. 금액과 종류는 만든 뒤 바뀌지 않는다. */
@Getter
@Entity
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentItem {

    @Id
    private String paymentItemId;

    private String paymentId;
    private String tenantId;

    /** 결제 안의 순서(1부터). billing이 준 순서 */
    private int itemSeq;

    @Enumerated(EnumType.STRING)
    private ItemType itemType;

    private String sourceItemId;
    private int amount;

    /** 나누기 전에는 카드 결제액과 함께 null */
    private @Nullable Integer mileageAmount;

    private @Nullable Integer cardAmount;

    private PaymentItem(
            String paymentItemId, Payment payment, int itemSeq, ItemType itemType, String sourceItemId, int amount) {
        this.paymentItemId = paymentItemId;
        this.paymentId = payment.getPaymentId();
        this.tenantId = payment.getTenantId();
        this.itemSeq = itemSeq;
        this.itemType = itemType;
        this.sourceItemId = sourceItemId;
        this.amount = amount;
    }

    public static PaymentItem create(
            String paymentItemId, Payment payment, int itemSeq, ItemType itemType, String sourceItemId, int amount) {
        return new PaymentItem(paymentItemId, payment, itemSeq, itemType, sourceItemId, amount);
    }

    /** 이 항목의 마일리지 사용액을 정한다. 나머지가 카드 결제액이다. */
    void split(int usedMileage) {
        mileageAmount = usedMileage;
        cardAmount = amount - usedMileage;
    }
}
