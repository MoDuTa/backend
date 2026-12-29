package com.moduta.prediction.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CopySyncScheduleTest {

    @ParameterizedTest
    @CsvSource({
        "001, 2026-12-29T02:00:59+09:00, 2026-12-28",
        "001, 2026-12-29T02:01:00+09:00, 2026-12-29",
        "001, 2026-12-30T02:00:59+09:00, 2026-12-29",
        "075, 2026-12-29T02:14:59+09:00, 2026-12-28",
        "075, 2026-12-29T02:15:00+09:00, 2026-12-29",
        "001, 2026-12-28T17:01:00Z, 2026-12-29"
    })
    @DisplayName("F-PRD-07 새벽 2시에서 지자체마다 몇 분 늦춰 하루 한 번이고, 그 전에는 전날의 대조다")
    void startsOnceADay(String tenantId, OffsetDateTime now, LocalDate expected) {
        assertThat(new CopySyncSchedule(LocalTime.of(2, 0), tenantId).current(now))
                .isEqualTo(expected);
    }
}
