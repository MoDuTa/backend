package com.moduta.payment.domain.refund;

import com.moduta.payment.domain.payment.PaymentItem;

/**
 * 환불 금액을 카드 취소액과 마일리지 복구액으로 나눈 값(R-PAY-04, D-PAY-19).
 *
 * @param cardCancelAmount 카드 취소액(원)
 * @param mileageRestoreAmount 마일리지 복구액(P)
 */
public record RefundSplit(int cardCancelAmount, int mileageRestoreAmount) {

    /**
     * 원 항목의 비율로 나누되 수단마다 남은 금액을 넘지 않게 맞춘다. 잔액이 0원이 되는 환불은 두 잔액을 그대로 쓴다.
     *
     * @param item 성공한 결제의 항목
     * @param amount 환불 금액. 1원 이상이고 항목의 환불 가능 잔액 이하
     */
    public static RefundSplit of(PaymentItem item, int amount) {
        if (amount < 1 || amount > item.getRefundableAmount()) {
            throw new IllegalArgumentException("환불 금액 %d원이 잔액 %d원 안에 있지 않습니다: %s"
                    .formatted(amount, item.getRefundableAmount(), item.getPaymentItemId()));
        }
        int proportional = (int) ((long) amount * item.getSplitMileage() / item.getAmount());
        int atLeast = Math.max(0, amount - item.getRefundableCard());
        int atMost = Math.min(amount, item.getRefundableMileage());
        int mileage = Math.clamp(proportional, atLeast, atMost);
        return new RefundSplit(amount - mileage, mileage);
    }
}
