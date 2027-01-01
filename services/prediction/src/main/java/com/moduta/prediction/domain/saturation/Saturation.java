package com.moduta.prediction.domain.saturation;

import com.moduta.prediction.domain.relocation.StockStandard;
import org.jspecify.annotations.Nullable;

/**
 * 대여소 하나의 포화도 단계.
 *
 * @param unavailableReason 예측 불가일 때만 있다
 */
public record Saturation(SaturationLevel level, @Nullable UnavailableReason unavailableReason) {

    /**
     * 재고 기준과 최신 재고를 비교한다(R-PRD-02·03).
     *
     * @param hasStandards 이 지자체에 지금 쓸 수 있는 재고 기준이 하나라도 있는지
     */
    public static Saturation of(boolean hasStandards, @Nullable StockStandard standard, @Nullable Integer stockCount) {
        if (!hasStandards) {
            return unavailable(UnavailableReason.NO_VALID_STANDARD);
        }
        if (standard == null) {
            return unavailable(UnavailableReason.NOT_IN_STANDARD);
        }
        if (stockCount == null) {
            return unavailable(UnavailableReason.NO_STOCK);
        }
        if (stockCount > standard.maxStock()) {
            return new Saturation(SaturationLevel.SATURATED, null);
        }
        return new Saturation(
                stockCount < standard.minStock() ? SaturationLevel.SHORTAGE : SaturationLevel.NORMAL, null);
    }

    private static Saturation unavailable(UnavailableReason reason) {
        return new Saturation(SaturationLevel.UNAVAILABLE, reason);
    }
}
