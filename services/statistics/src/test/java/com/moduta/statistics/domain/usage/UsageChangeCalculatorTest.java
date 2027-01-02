package com.moduta.statistics.domain.usage;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.statistics.domain.usage.UsageChangeCalculator.CountChange;
import com.moduta.statistics.domain.usage.UsageChangeCalculator.UniqueUserSummary;
import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UsageChangeCalculatorTest {

    @Test
    @DisplayName("API-STT-01 대여 건수 증감률은 소수 첫째 자리 반올림이고 직전 0건이면 증감은 유지하고 증감률만 NO_PREVIOUS")
    void calculatesRentalChangeAndHandlesZeroPrevious() {
        CountChange normal = UsageChangeCalculator.calculateRentalChange(18250, 17000);
        assertThat(normal.change()).isEqualTo(1250);
        assertThat(normal.changeRate()).isEqualByComparingTo(new BigDecimal("7.4"));
        assertThat(normal.unavailableReason()).isNull();

        CountChange zeroPrev = UsageChangeCalculator.calculateRentalChange(5, 0);
        assertThat(zeroPrev.change()).isEqualTo(5);
        assertThat(zeroPrev.changeRate()).isNull();
        assertThat(zeroPrev.unavailableReason()).isEqualTo(UnavailableReason.NO_PREVIOUS);
    }

    @Test
    @DisplayName("R-STT-03, D-STT-11 실이용자 수는 2년 보관 경과 구간(조회 기간 vs 직전 기간만 경과)을 구분한다")
    void separatesRetentionExpiredBetweenCurrentAndPreviousPeriod() {
        UniqueUserSummary bothValid = UsageChangeCalculator.calculateUniqueUserSummary(5400L, false, 5200L, false);
        assertThat(bothValid.uniqueUsers()).isEqualTo(5400L);
        assertThat(bothValid.uniqueUsersChange()).isEqualTo(200L);
        assertThat(bothValid.uniqueUsersChangeRate()).isEqualByComparingTo(new BigDecimal("3.8"));
        assertThat(bothValid.uniqueUsersChangeUnavailableReason()).isNull();

        UniqueUserSummary onlyPreviousExpired =
                UsageChangeCalculator.calculateUniqueUserSummary(5400L, false, null, true);
        assertThat(onlyPreviousExpired.uniqueUsers()).isEqualTo(5400L);
        assertThat(onlyPreviousExpired.uniqueUsersUnavailableReason()).isNull();
        assertThat(onlyPreviousExpired.previousUniqueUsers()).isNull();
        assertThat(onlyPreviousExpired.uniqueUsersChange()).isNull();
        assertThat(onlyPreviousExpired.uniqueUsersChangeRate()).isNull();
        assertThat(onlyPreviousExpired.uniqueUsersChangeUnavailableReason())
                .isEqualTo(UnavailableReason.RETENTION_EXPIRED);

        UniqueUserSummary currentExpired = UsageChangeCalculator.calculateUniqueUserSummary(null, true, null, true);
        assertThat(currentExpired.uniqueUsers()).isNull();
        assertThat(currentExpired.uniqueUsersUnavailableReason()).isEqualTo(UnavailableReason.RETENTION_EXPIRED);
        assertThat(currentExpired.uniqueUsersChange()).isNull();
        assertThat(currentExpired.uniqueUsersChangeRate()).isNull();
        assertThat(currentExpired.uniqueUsersChangeUnavailableReason()).isEqualTo(UnavailableReason.RETENTION_EXPIRED);

        UniqueUserSummary zeroPrevious = UsageChangeCalculator.calculateUniqueUserSummary(5L, false, 0L, false);
        assertThat(zeroPrevious.uniqueUsersChange()).isEqualTo(5L);
        assertThat(zeroPrevious.uniqueUsersChangeRate()).isNull();
        assertThat(zeroPrevious.uniqueUsersChangeUnavailableReason()).isEqualTo(UnavailableReason.NO_PREVIOUS);
    }
}
