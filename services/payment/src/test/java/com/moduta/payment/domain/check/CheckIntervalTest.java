package com.moduta.payment.domain.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CheckIntervalTest {

    @ParameterizedTest
    @CsvSource({"1,PT1M", "9,PT1M", "10,PT10M", "11,PT1H", "12,PT1H", "500,PT1H"})
    @DisplayName("D-PAY-13 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간 간격이다")
    void widens(int checkCount, Duration next) {
        assertThat(CheckInterval.after(checkCount)).isEqualTo(next);
    }

    @ParameterizedTest
    @CsvSource({
        "1,PT1M,false",
        "10,PT19M59S,false",
        "11,PT1M,true",
        "500,PT1M,true",
        "1,PT19M59S,false",
        "1,PT20M,true",
        "3,PT5H,true"
    })
    @DisplayName("D-PAY-13 확인이 10회를 넘거나 결과를 모른 채 20분이 지나면 알린다")
    void alertsByCountOrTime(int checkCount, Duration elapsed, boolean expected) {
        OffsetDateTime since = OffsetDateTime.parse("2026-12-19T10:00:00+09:00");

        assertThat(CheckInterval.needsAlert(checkCount, since, since.plus(elapsed)))
                .isEqualTo(expected);
    }
}
