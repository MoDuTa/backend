package com.moduta.settlement.domain.monthly;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.moduta.common.core.error.BusinessException;
import com.moduta.settlement.domain.SettlementErrorCode;
import java.time.LocalDate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MonthRangeTest {

    @Test
    @DisplayName("F-SET-01 2단계 두 달을 포함해 12개월까지 조회한다")
    void acceptsTwelveMonths() {
        assertThat(MonthRange.of("2026-01", "2026-12").months())
                .hasSize(12)
                .startsWith(LocalDate.of(2026, 1, 1))
                .endsWith(LocalDate.of(2026, 12, 1));
        assertThat(MonthRange.of("2026-12", "2026-12").months()).containsExactly(LocalDate.of(2026, 12, 1));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-01, 2027-01",
        "2026-12, 2026-11",
        "2026-13, 2026-13",
        "2026-1, 2026-12",
        "2026-12-01, 2026-12",
        "'', 2026-12",
        "2026-12, ''"
    })
    @DisplayName("F-SET-01 E1 12개월을 넘거나 시작이 늦거나 형식이 틀린 기간은 거절한다")
    void rejectsInvalid(String from, String to) {
        assertThatThrownBy(() -> MonthRange.of(from, to))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        rejection -> assertThat(rejection.getErrorCode())
                                .isEqualTo(SettlementErrorCode.SET_INVALID_MONTH_RANGE));
    }
}
