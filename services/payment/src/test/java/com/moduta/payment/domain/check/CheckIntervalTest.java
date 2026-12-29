package com.moduta.payment.domain.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CheckIntervalTest {

    @ParameterizedTest
    @CsvSource({"1,PT1M,false", "9,PT1M,false", "10,PT10M,false", "11,PT1H,true", "12,PT1H,true", "500,PT1H,true"})
    @DisplayName("D-PAY-13 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간이고 10회를 넘으면 알린다")
    void widens(int checkCount, Duration next, boolean isOver) {
        assertThat(CheckInterval.after(checkCount)).isEqualTo(next);
        assertThat(CheckInterval.isOverThreshold(checkCount)).isEqualTo(isOver);
    }
}
