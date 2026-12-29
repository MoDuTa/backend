package com.moduta.payment.domain.payment;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 결제의 마일리지 사용액을 항목별로 나눈다(R-PAY-02, D-PAY-05). */
public final class MileageSplit {

    private MileageSplit() {}

    /**
     * 항목 금액의 비율로 나눠 1P 미만을 버린다. 남는 P는 금액이 큰 항목부터 그 항목의 남은 금액까지 채운다.
     *
     * @param items 결제의 모든 항목. 금액이 같은 항목은 이 순서대로 채운다
     * @param mileageAmount 0 이상, 항목 금액의 합 이하
     */
    public static void apply(List<PaymentItem> items, int mileageAmount) {
        long total = items.stream().mapToLong(PaymentItem::getAmount).sum();
        if (mileageAmount < 0 || mileageAmount > total) {
            throw new IllegalArgumentException("마일리지 사용액은 항목 금액의 합을 넘지 못합니다: " + mileageAmount + ", " + total);
        }
        Map<PaymentItem, Integer> shares = new LinkedHashMap<>();
        int remainder = mileageAmount;
        for (PaymentItem item : items) {
            int share = (int) ((long) mileageAmount * item.getAmount() / total);
            shares.put(item, share);
            remainder -= share;
        }
        // 정렬이 안정적이라 금액이 같으면 받은 순서가 남는다
        List<PaymentItem> largestFirst = items.stream()
                .sorted(Comparator.comparingInt(PaymentItem::getAmount).reversed())
                .toList();
        for (PaymentItem item : largestFirst) {
            int share = shares.getOrDefault(item, 0);
            int added = Math.min(remainder, item.getAmount() - share);
            item.split(share + added);
            remainder -= added;
        }
    }
}
