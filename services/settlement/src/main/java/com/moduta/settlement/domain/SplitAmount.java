package com.moduta.settlement.domain;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * 카드와 마일리지로 나뉜 금액. 수납이면 결제액과 사용액, 환불이면 취소액과 복구액이다.
 *
 * @param total 두 몫의 합(원). 0보다 크다
 * @param card 카드 몫(원)
 * @param mileage 마일리지 몫(P)
 */
public record SplitAmount(int total, int card, int mileage) {

    public SplitAmount {
        if (!isValid(total, card, mileage)) {
            throw new IllegalArgumentException("금액이 카드와 마일리지의 합과 다르거나 0보다 크지 않습니다");
        }
    }

    /** 받은 금액을 확인한다(F-SET-04 2단계, F-SET-05 1단계). 비었거나 맞지 않으면 값이 없다. */
    public static Optional<SplitAmount> of(@Nullable Integer total, @Nullable Integer card, @Nullable Integer mileage) {
        if (total == null || card == null || mileage == null || !isValid(total, card, mileage)) {
            return Optional.empty();
        }
        return Optional.of(new SplitAmount(total, card, mileage));
    }

    private static boolean isValid(int total, int card, int mileage) {
        return total > 0 && card >= 0 && mileage >= 0 && (long) card + mileage == total;
    }
}
