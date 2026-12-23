package com.moduta.rental.regional.domain.copy;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReconcileScheduleTest {

    @ParameterizedTest
    @CsvSource({
        "001, 2026-12-24T02:00:59+09:00, 2026-12-23",
        "001, 2026-12-24T02:01:00+09:00, 2026-12-24",
        "001, 2026-12-25T02:00:59+09:00, 2026-12-24",
        "075, 2026-12-24T02:14:59+09:00, 2026-12-23",
        "075, 2026-12-24T02:15:00+09:00, 2026-12-24",
        "001, 2026-12-23T17:01:00Z, 2026-12-24"
    })
    @DisplayName("F-RNT-26 3단계 자전거·대여소·지자체 상태는 새벽 2시에서 지자체마다 몇 분 늦춰 하루 한 번이다")
    void startsOnceADay(String tenantId, OffsetDateTime now, LocalDate expected) {
        ReconcileSchedule schedule = new ReconcileSchedule(LocalTime.of(2, 0), tenantId);

        assertThat(schedule.current(CopyTarget.BIKE, now)).isEqualTo(new ReconcileSlot(CopyTarget.BIKE, expected, 0));
        assertThat(schedule.current(CopyTarget.TENANT, now))
                .isEqualTo(new ReconcileSlot(CopyTarget.TENANT, expected, 0));
    }

    @ParameterizedTest
    @CsvSource({
        "001, 2026-12-24T09:00:59+09:00, 2026-12-24, 8",
        "001, 2026-12-24T09:01:00+09:00, 2026-12-24, 9",
        "001, 2026-12-24T00:00:30+09:00, 2026-12-23, 23",
        "059, 2026-12-24T00:59:00+09:00, 2026-12-24, 0"
    })
    @DisplayName("F-RNT-26 3단계 정책은 1시간마다이고, 지자체마다 몇 분 늦춘다")
    void startsPolicyEveryHour(String tenantId, OffsetDateTime now, LocalDate date, int slotNo) {
        ReconcileSchedule schedule = new ReconcileSchedule(LocalTime.of(2, 0), tenantId);

        assertThat(schedule.current(CopyTarget.POLICY, now))
                .isEqualTo(new ReconcileSlot(CopyTarget.POLICY, date, slotNo));
    }
}
