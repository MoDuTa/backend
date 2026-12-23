package com.moduta.simulator.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SyncScheduleTest {

    @ParameterizedTest
    @CsvSource({
        "2026-12-24T09:00:00+09:00, 001, 2026-12-25T02:01:00+09:00",
        "2026-12-24T01:59:59+09:00, 001, 2026-12-24T02:01:00+09:00",
        "2026-12-24T02:01:00+09:00, 001, 2026-12-25T02:01:00+09:00",
        "2026-12-23T16:59:00Z, 002, 2026-12-24T02:02:00+09:00",
        "2026-12-24T09:00:00+09:00, 061, 2026-12-25T02:01:00+09:00",
        "2026-12-24T09:00:00+09:00, 120, 2026-12-25T02:00:00+09:00",
    })
    @DisplayName("F-SIM-11 5단계 대조 시각은 한국 시각 02시부터 지자체 번호로 나눈다")
    void spreadsByTenant(OffsetDateTime now, String tenantId, OffsetDateTime expected) {
        assertThat(SyncSchedule.nextAfter(now, tenantId)).isEqualTo(expected);
    }
}
