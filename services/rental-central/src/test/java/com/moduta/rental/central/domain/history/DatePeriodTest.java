package com.moduta.rental.central.domain.history;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.Period;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class DatePeriodTest {

    private static final LocalDate TODAY = LocalDate.parse("2026-12-29");

    @ParameterizedTest
    @CsvSource({
        ",,2026-09-29,2026-12-29",
        "2026-12-01,,2026-12-01,2026-12-29",
        ",2025-05-31,2025-02-28,2025-05-31",
        "2025-01-01,2025-02-01,2025-01-01,2025-02-01"
    })
    @DisplayName("D-RNT-213 끝을 보내지 않으면 오늘까지, 시작을 보내지 않으면 끝에서 기본 기간을 거꾸로 센 날부터다")
    void fillsMissingDates(
            @Nullable LocalDate from, @Nullable LocalDate to, LocalDate expectedFrom, LocalDate expectedTo) {
        assertThat(DatePeriod.of(from, to, TODAY, Period.ofMonths(3)))
                .isEqualTo(new DatePeriod(expectedFrom, expectedTo));
    }

    @ParameterizedTest
    @CsvSource({
        "2025-12-29,2026-12-29,false",
        "2025-12-28,2026-12-29,true",
        // 1년 전에 같은 날짜가 없으면 그달 말일로 본다
        "2027-02-28,2028-02-29,false",
        "2027-02-27,2028-02-29,true",
        "2024-02-29,2025-02-28,false",
        "2024-02-29,2025-03-01,true"
    })
    @DisplayName("D-RNT-213 끝 날짜에서 1년을 거꾸로 센 날보다 앞에서 시작하면 1년을 넘은 기간이다")
    void countsYearBackwards(LocalDate from, LocalDate to, boolean isLonger) {
        assertThat(new DatePeriod(from, to).isLongerThanYear()).isEqualTo(isLonger);
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-29,2026-12-29,true",
        "2026-12-30,2026-12-29,false",
        "-0001-01-01,2026-12-29,false",
        "2026-12-29,+10000-01-01,false"
    })
    @DisplayName("API-RNT-24 끝이 시작보다 앞이거나 연도가 네 자리가 아니면 틀린 기간이다")
    void validates(LocalDate from, LocalDate to, boolean isValid) {
        assertThat(new DatePeriod(from, to).isValid()).isEqualTo(isValid);
    }

    @Test
    @DisplayName("API-RNT-24 두 날짜를 모두 포함하고 한국 날짜로 센다")
    void includesBothDates() {
        DatePeriod period = new DatePeriod(LocalDate.parse("2026-12-28"), TODAY);

        assertThat(period.startsAt()).isEqualTo(OffsetDateTime.parse("2026-12-28T00:00:00+09:00"));
        assertThat(period.endsBefore()).isEqualTo(OffsetDateTime.parse("2026-12-30T00:00:00+09:00"));
    }
}
