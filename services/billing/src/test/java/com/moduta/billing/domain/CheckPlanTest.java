package com.moduta.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CheckPlanTest {

    private static final OffsetDateTime NOW = OffsetDateTime.parse("2026-12-24T09:00:00+09:00");

    @ParameterizedTest
    @CsvSource({
        "1, 5, 1, false",
        "9, 13, 1, false",
        // 10회째 뒤 10분은 20분이 되는 때까지만 기다린다
        "10, 5, 10, false",
        "10, 14, 6, false",
        "10, 19, 1, false",
        "11, 15, 60, true",
        // 한 회차에 몇 건만 확인해 횟수가 적어도 20분이 지나면 알린다
        "2, 19, 1, false",
        "2, 20, 1, true",
        "10, 20, 10, true",
        "12, 90, 60, true"
    })
    @DisplayName("F-BIL-21 4단계·D-BIL-25 10회까지 1분, 10분, 1시간 간격이고 10회나 20분을 넘으면 알린다. 알리기 전에는 20분이 되는 때를 넘겨 잡지 않는다")
    void widens(int checkCount, int unresolvedMinutes, int nextMinutes, boolean needsAlert) {
        assertThat(CheckPlan.widening(checkCount, NOW.minusMinutes(unresolvedMinutes), NOW))
                .isEqualTo(new CheckPlan(checkCount, NOW.plusMinutes(nextMinutes), needsAlert));
    }

    @Test
    @DisplayName("F-BIL-21 4단계·D-BIL-25 20분은 분 단위로 세어, 요청한 초가 회차보다 늦어도 20분 뒤 회차에 알린다")
    void countsByMinute() {
        OffsetDateTime requestedAt = NOW.minusMinutes(20).plusSeconds(27);

        assertThat(CheckPlan.widening(3, requestedAt, NOW).needsAlert()).isTrue();
        assertThat(CheckPlan.everyRound(3, requestedAt, NOW).needsAlert()).isTrue();
        assertThat(CheckPlan.widening(10, requestedAt, NOW.minusMinutes(1))).isEqualTo(new CheckPlan(10, NOW, false));
    }

    @ParameterizedTest
    @CsvSource({"1, 0, false", "10, 10, false", "11, 11, true", "3, 20, true", "500, 500, true"})
    @DisplayName("F-BIL-21 4단계·D-BIL-24 결제 번호를 받지 못한 시도는 오래돼도 1분 간격을 유지한다")
    void keepsEveryRound(int checkCount, int unresolvedMinutes, boolean needsAlert) {
        assertThat(CheckPlan.everyRound(checkCount, NOW.minusMinutes(unresolvedMinutes), NOW))
                .isEqualTo(new CheckPlan(checkCount, NOW.plusMinutes(1), needsAlert));
    }
}
