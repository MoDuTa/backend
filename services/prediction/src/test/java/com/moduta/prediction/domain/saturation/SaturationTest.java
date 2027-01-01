package com.moduta.prediction.domain.saturation;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.prediction.domain.relocation.StockStandard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SaturationTest {

    private static final StockStandard STANDARD = new StockStandard("001-S1", 5, 10, 18);

    @ParameterizedTest
    @CsvSource({"0,SHORTAGE", "4,SHORTAGE", "5,NORMAL", "18,NORMAL", "19,SATURATED"})
    @DisplayName("R-PRD-02 최소·최대 재고와 같으면 정상이고, 벗어나면 부족이나 포화다")
    void comparesStock(int stockCount, SaturationLevel level) {
        assertThat(Saturation.of(true, STANDARD, stockCount)).isEqualTo(new Saturation(level, null));
    }

    @Test
    @DisplayName("R-PRD-03 예측 불가 사유가 여럿이면 재고 기준 전체, 이 대여소의 기준, 재고 순서로 고른다")
    void choosesFirstReason() {
        assertThat(Saturation.of(false, null, null).unavailableReason()).isEqualTo(UnavailableReason.NO_VALID_STANDARD);
        assertThat(Saturation.of(true, null, null).unavailableReason()).isEqualTo(UnavailableReason.NOT_IN_STANDARD);
        assertThat(Saturation.of(true, STANDARD, null))
                .isEqualTo(new Saturation(SaturationLevel.UNAVAILABLE, UnavailableReason.NO_STOCK));
    }
}
