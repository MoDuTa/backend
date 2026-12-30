package com.moduta.rental.regional.domain.rental;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class FeeTermsTest {

    private static final OffsetDateTime DUE = OffsetDateTime.parse("2026-12-19T15:00:12+09:00");

    @ParameterizedTest
    @CsvSource({
        "2026-12-19T14:30:00+09:00, 0, false",
        "2026-12-19T15:05:12+09:00, 0, false",
        "2026-12-19T15:05:13+09:00, 500, true",
        "2026-12-19T15:10:12+09:00, 500, true",
        "2026-12-19T15:10:13+09:00, 1000, true",
        "2026-12-19T15:20:40+09:00, 1500, true"
    })
    @DisplayName("R-RNT-10 유예시간 안이면 0원이고, 넘기면 반납 예정 시각부터 과금 단위로 올려 센다")
    void countsFromDue(OffsetDateTime endedAt, int fee, boolean isLate) {
        FeeTerms terms = new FeeTerms("P1", 10, 500, 5, null, 24);

        assertThat(terms.overFee(DUE, endedAt)).isEqualTo(fee);
        assertThat(terms.isLate(DUE, endedAt)).isEqualTo(isLate);
    }

    @ParameterizedTest
    @CsvSource({"3000, 3000", "100000, 12000", ", 12000"})
    @DisplayName("R-RNT-10, D-RNT-182 도난 전환 예정 시각까지만 세고 요금 상한을 넘겨 받지 않는다")
    void stopsAtLimit(Integer feeCap, int fee) {
        FeeTerms terms = new FeeTerms("P1", 10, 500, 5, feeCap, 4);

        assertThat(terms.overFee(DUE, DUE.plusHours(4))).isEqualTo(fee);
        assertThat(terms.overFee(DUE, DUE.plusDays(3))).isEqualTo(fee);
    }

    @ParameterizedTest
    @CsvSource({"0, true", "500, true"})
    @DisplayName("D-RNT-133 유예시간을 넘기면 초과 요금이 0원이어도 늦은 반납이다")
    void isLateEvenIfFree(int unitFee, boolean isLate) {
        FeeTerms terms = new FeeTerms("P1", 10, unitFee, 5, null, 4);

        assertThat(terms.isLate(DUE, DUE.plusMinutes(6))).isEqualTo(isLate);
        assertThat(terms.overFee(DUE, DUE.plusMinutes(6))).isEqualTo(unitFee);
    }
}
