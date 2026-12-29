package com.moduta.statistics.domain.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.statistics.domain.StatisticsErrorCode;
import com.moduta.statistics.domain.usage.UsagePeriod.DateBucket;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UsagePeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    @Test
    @DisplayName("API-STT-01 1M 프리셋은 오늘 기준 1개월 전 다음 날부터 오늘까지와 동일 일수 직전 동기간을 계산한다")
    void resolvesOneMonthPresetAndPreviousPeriod() {
        UsagePeriod period = UsagePeriod.resolve("1M", null, null, "MONTH", TODAY);

        assertThat(period.startDate()).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(period.endDate()).isEqualTo(LocalDate.of(2026, 12, 19));
        assertThat(period.days()).isEqualTo(30);
        assertThat(period.previousStartDate()).isEqualTo(LocalDate.of(2026, 10, 21));
        assertThat(period.previousEndDate()).isEqualTo(LocalDate.of(2026, 11, 19));
        assertThat(period.buckets())
                .containsExactly(
                        new DateBucket(LocalDate.of(2026, 11, 20), LocalDate.of(2026, 11, 30)),
                        new DateBucket(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 19)));
    }

    @Test
    @DisplayName("R-STT-03 3월 1일~31일(31일) 조회 시 직전 동기간은 1월 29일~2월 28일이다")
    void calculatesSameDayCountPreviousPeriod() {
        UsagePeriod period = UsagePeriod.resolve(null, "2026-03-01", "2026-03-31", "MONTH", TODAY);

        assertThat(period.days()).isEqualTo(31);
        assertThat(period.previousStartDate()).isEqualTo(LocalDate.of(2026, 1, 29));
        assertThat(period.previousEndDate()).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    @Test
    @DisplayName("API-STT-01 주(WEEK) 구간은 월요일~일요일 기준이며 첫 구간과 끝 구간은 조회 기간으로 자른다")
    void splitsWeekBucketsOnIsoMondayToSunday() {
        // 2026-12-16은 수요일, 2026-12-22는 화요일
        UsagePeriod period = UsagePeriod.resolve(null, "2026-12-16", "2026-12-22", "WEEK", LocalDate.of(2026, 12, 25));

        List<DateBucket> buckets = period.buckets();
        assertThat(buckets)
                .containsExactly(
                        new DateBucket(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 20)),
                        new DateBucket(LocalDate.of(2026, 12, 21), LocalDate.of(2026, 12, 22)));
    }

    @Test
    @DisplayName("F-STT-01 직접 설정 최대 1년 경계(종료일 1년 전 다음 날)는 허용하고 하루 더 이르면 STT_INVALID_PERIOD로 거절한다")
    void validatesMaxOneYearBoundary() {
        UsagePeriod maxAllowed = UsagePeriod.resolve(null, "2025-12-20", "2026-12-19", "DAY", TODAY);
        assertThat(maxAllowed.days()).isEqualTo(365);

        assertThatThrownBy(() -> UsagePeriod.resolve(null, "2025-12-19", "2026-12-19", "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_PERIOD);
    }

    @ParameterizedTest
    @CsvSource({"2026-12-19,2026-12-18", "2026-12-01,2026-12-20", "2025-01-01,2026-12-19"})
    @DisplayName("F-STT-01 E1 시작일 역전, 미래 종료일, 최대 1년 초과는 STT_INVALID_PERIOD로 거절한다")
    void rejectsInvalidPeriod(String start, String end) {
        assertThatThrownBy(() -> UsagePeriod.resolve(null, start, end, "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_PERIOD);
    }

    @Test
    @DisplayName("API-STT-01 period와 날짜 동시 지정, 둘 다 누락, 잘못된 형식은 STT_INVALID_INPUT으로 거절한다")
    void rejectsInvalidInputCombinations() {
        assertThatThrownBy(() -> UsagePeriod.resolve("1M", "2026-12-01", "2026-12-19", "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
        assertThatThrownBy(() -> UsagePeriod.resolve(null, null, null, "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
        assertThatThrownBy(() -> UsagePeriod.resolve(null, "2026-12-01", null, "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
        assertThatThrownBy(() -> UsagePeriod.resolve("2M", null, null, "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
        assertThatThrownBy(() -> UsagePeriod.resolve(null, "2026-02-30", "2026-03-01", "DAY", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
        assertThatThrownBy(() -> UsagePeriod.resolve("1M", null, null, "YEAR", TODAY))
                .isInstanceOf(BusinessException.class)
                .extracting("errorCode")
                .isEqualTo(StatisticsErrorCode.STT_INVALID_INPUT);
    }
}
