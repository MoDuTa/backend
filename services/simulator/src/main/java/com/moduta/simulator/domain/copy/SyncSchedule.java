package com.moduta.simulator.domain.copy;

import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** 사본 대조 시각(안). 02시부터 지자체 번호를 60으로 나눈 나머지만큼 분을 더해, 모든 지자체의 대조가 한꺼번에 돌지 않게 한다(ERD 3.12). */
public final class SyncSchedule {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private SyncSchedule() {}

    /** {@code now}보다 뒤인 첫 대조 시각 */
    public static OffsetDateTime nextAfter(OffsetDateTime now, String tenantId) {
        LocalTime time = LocalTime.of(2, Integer.parseInt(tenantId) % 60);
        ZonedDateTime today = now.atZoneSameInstant(KOREA).with(time);
        ZonedDateTime next = today.toInstant().isAfter(now.toInstant()) ? today : today.plusDays(1);
        return next.toOffsetDateTime();
    }
}
