package com.moduta.rental.regional.domain.rental;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.rental.regional.domain.copy.PolicyVersion;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 30분에 1,000원, 유예시간 10분, 도난 기준 4시간 */
class FeeItemsTest {

    private static final OffsetDateTime DUE = OffsetDateTime.parse("2026-12-19T15:00:00+09:00");

    @ParameterizedTest
    @CsvSource({
        "2026-12-19T14:40:00,0",
        "2026-12-19T15:00:00,0",
        "2026-12-19T15:10:00,0",
        "2026-12-19T15:10:01,1000",
        "2026-12-19T15:20:28,1000",
        "2026-12-19T15:30:00,1000",
        "2026-12-19T15:30:01,2000",
        "2026-12-19T18:59:59,8000",
        "2026-12-19T19:00:00,8000",
        "2026-12-20T11:00:00,8000"
    })
    @DisplayName("R-RNT-10 유예시간을 넘으면 전체 초과 시간을 과금 단위로 올려 세고, 도난 전환 예정 시각까지만 센다")
    void calculates(String endedAt, int fee) {
        assertThat(items(null).calculate(DUE, OffsetDateTime.parse(endedAt + "+09:00")))
                .isEqualTo(fee);
    }

    @Test
    @DisplayName("R-RNT-10 상한이 있으면 상한까지만 받고, 단위 요금이 커도 넘치지 않는다")
    void appliesCap() {
        assertThat(items(3000).calculate(DUE, DUE.plusHours(3))).isEqualTo(3000);
        assertThat(items(3000).calculate(DUE, DUE.plusMinutes(31))).isEqualTo(2000);
        assertThat(items(3000).calculate(DUE, DUE.plusDays(3))).isEqualTo(3000);
        FeeItems large = new FeeItems("P1", 1, Integer.MAX_VALUE, 0, 50_000, 24);
        assertThat(large.calculate(DUE, DUE.plusHours(24))).isEqualTo(50_000);
    }

    @ParameterizedTest
    @CsvSource({"2026-12-19T15:10:00,false", "2026-12-19T15:10:01,true", "2026-12-21T15:00:00,true"})
    @DisplayName("D-RNT-133 늦은 반납은 실제 종료 시각이 반납 예정 시각과 유예시간을 넘었는지로 정한다")
    void decidesLateReturn(String endedAt, boolean isLate) {
        assertThat(items(null).isLateReturn(DUE, OffsetDateTime.parse(endedAt + "+09:00")))
                .isEqualTo(isLate);
    }

    @Test
    @DisplayName("R-RNT-10 초 단위로 정해진 반납 예정 시각부터 센다")
    void countsFromSecond() {
        OffsetDateTime due = DUE.plusSeconds(12);

        assertThat(items(null).calculate(due, due.plusMinutes(10))).isZero();
        assertThat(items(null).calculate(due, due.plusMinutes(30))).isEqualTo(1000);
        assertThat(items(null).calculate(due, due.plusMinutes(30).plusSeconds(1)))
                .isEqualTo(2000);
    }

    @Test
    @DisplayName("D-RNT-133 유예시간을 넘기면 초과 요금이 0원이어도 늦은 반납이다")
    void isLateEvenIfFree() {
        FeeItems free = new FeeItems("P1", 30, 0, 10, null, 4);

        assertThat(free.calculate(DUE, DUE.plusMinutes(11))).isZero();
        assertThat(free.isLateReturn(DUE, DUE.plusMinutes(11))).isTrue();
    }

    @ParameterizedTest
    @CsvSource({",,,4", "30,1000,10,"})
    @DisplayName("D-RNT-221 과금 단위·단위 요금·유예시간이나 도난 기준이 비어 있는 버전은 요금 항목이 없다")
    void isEmptyWithoutItem(
            @Nullable Integer unitMinutes,
            @Nullable Integer unitFee,
            @Nullable Integer graceMinutes,
            @Nullable Integer theftHours) {
        assertThat(FeeItems.of(
                        PolicyVersion.of("P1", 1L, DUE, unitMinutes, unitFee, graceMinutes, null, theftHours, 24)))
                .isEmpty();
    }

    private static FeeItems items(@Nullable Integer feeCap) {
        return new FeeItems("P1", 30, 1000, 10, feeCap, 4);
    }
}
