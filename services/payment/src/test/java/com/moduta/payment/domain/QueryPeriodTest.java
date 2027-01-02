package com.moduta.payment.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import java.time.OffsetDateTime;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class QueryPeriodTest {

    @Test
    @DisplayName("D-PAY-03 월과 날짜는 한국 시간의 자정에 시작하고 끝난다")
    void startsAtKoreanMidnight() {
        assertThat(QueryPeriod.ofMonth("2026-12")).isEqualTo(period("2026-12-01", "2027-01-01"));
        assertThat(QueryPeriod.ofDate("2028-02-29")).isEqualTo(period("2028-02-29", "2028-03-01"));
        assertThat(QueryPeriod.ofDates("2026-12-01", "2026-12-19")).isEqualTo(period("2026-12-01", "2026-12-20"));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-01-01, 2026-12-31",
        "2026-12-19, 2026-12-19",
        "2026-03-15, 2027-03-14",
        "2027-03-01, 2028-02-29",
        "2028-02-29, 2029-02-28"
    })
    @DisplayName("F-PAY-04 입력 시작일과 종료일을 포함해 12개월까지 받는다")
    void acceptsTwelveMonths(String from, String to) {
        assertThat(QueryPeriod.ofDates(from, to).from()).isEqualTo(from + "T00:00:00+09:00");
    }

    @ParameterizedTest
    @CsvSource({"2026-01-01, 2027-01-01", "2026-03-14, 2027-03-14", "2026-12-20, 2026-12-19"})
    @DisplayName("F-PAY-04 입력 12개월을 하루라도 넘거나 시작일이 종료일보다 늦으면 거절한다")
    void rejectsWrongRange(String from, String to) {
        rejected(() -> QueryPeriod.ofDates(from, to));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "2026-12", "2026-13-01", "2026-02-29", "2026-1-1", "20261201", "+12026-12-01"})
    @DisplayName("API-PAY-04·05·13·14 날짜가 없거나 형식이 틀리거나 없는 날이면 거절한다")
    void rejectsWrongDate(String date) {
        rejected(() -> QueryPeriod.ofDate(date));
        rejected(() -> QueryPeriod.ofDates(date, "2026-12-19"));
        rejected(() -> QueryPeriod.ofDates("2026-12-19", date));
    }

    @ParameterizedTest
    @CsvSource({
        ", , 2026-09-19, 2026-12-20",
        "2020-01-01, , 2020-01-01, 2026-12-20",
        ", 2026-10-01, 2026-09-19, 2026-10-02",
        "2020-01-01, 2026-12-31, 2020-01-01, 2027-01-01"
    })
    @DisplayName("F-PAY-03 입력 시작일이 없으면 오늘에서 3개월 전, 종료일이 없으면 오늘이고 길이를 제한하지 않는다")
    void fillsMissingDates(@Nullable String from, @Nullable String to, String first, String until) {
        // UTC로는 아직 전날이다
        OffsetDateTime now = OffsetDateTime.parse("2026-12-18T15:30:00Z");

        assertThat(QueryPeriod.ofOptionalDates(from, to, now)).isEqualTo(period(first, until));
    }

    @Test
    @DisplayName("F-PAY-03 입력 3개월 전에 같은 날이 없으면 그달의 마지막 날부터다")
    void startsAtLastDayOfMonth() {
        OffsetDateTime now = OffsetDateTime.parse("2026-05-31T10:00:00+09:00");

        assertThat(QueryPeriod.ofOptionalDates(null, null, now)).isEqualTo(period("2026-02-28", "2026-06-01"));
    }

    @ParameterizedTest
    @CsvSource({"'', ", ", ''", "2026-13-01, ", ", 2026-1-1", "2026-12-20, ", "2026-12-19, 2026-12-18", ", 2026-09-18"})
    @DisplayName("API-PAY-03 넣은 날짜가 비었거나 형식이 틀리거나 시작일이 종료일보다 늦으면 거절한다")
    void rejectsWrongOptionalDates(@Nullable String from, @Nullable String to) {
        rejected(() -> QueryPeriod.ofOptionalDates(from, to, OffsetDateTime.parse("2026-12-19T10:00:00+09:00")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "2026", "2026-13", "2026-00", "2026-1", "202612", "2026-12-01", "+12026-12"})
    @DisplayName("API-PAY-10~12 월이 없거나 형식이 틀리면 거절한다")
    void rejectsWrongMonth(String month) {
        rejected(() -> QueryPeriod.ofMonth(month));
    }

    private static void rejected(ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_PERIOD_INVALID));
    }

    private static QueryPeriod period(String from, String until) {
        return new QueryPeriod(
                OffsetDateTime.parse(from + "T00:00:00+09:00"), OffsetDateTime.parse(until + "T00:00:00+09:00"));
    }
}
