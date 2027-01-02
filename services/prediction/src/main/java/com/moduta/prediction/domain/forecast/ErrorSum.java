package com.moduta.prediction.domain.forecast;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.jspecify.annotations.Nullable;

/**
 * 오차 절댓값의 합(R-PRD-07). 나눠 읽은 합을 더한 뒤 마지막에 한 번만 나눠 평균을 낸다.
 *
 * @param stockCount 재고 오차가 있는 수
 */
public record ErrorSum(long count, BigDecimal rent, BigDecimal giveback, long stockCount, BigDecimal stock) {

    /** 평균과 비율의 소수 자릿수(안) */
    private static final int SCALE = 4;

    public ErrorSum plus(ErrorSum other) {
        return new ErrorSum(
                count + other.count,
                rent.add(other.rent),
                giveback.add(other.giveback),
                stockCount + other.stockCount,
                stock.add(other.stock));
    }

    public BigDecimal rentMae() {
        return divide(rent, count);
    }

    public BigDecimal returnMae() {
        return divide(giveback, count);
    }

    /** 재고 오차가 하나도 없으면 null이다. */
    public @Nullable BigDecimal stockMae() {
        return stockCount == 0 ? null : divide(stock, stockCount);
    }

    public static BigDecimal divide(BigDecimal sum, long count) {
        return sum.divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
    }
}
