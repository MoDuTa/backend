package com.moduta.rental.regional.domain.copy;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * 사본 대조의 시각(안). 지자체 번호를 60으로 나눈 나머지만큼 분을 늦춰, 모든 지자체가 한꺼번에 원본을 부르지 않게 한다.
 *
 * <p>시각이 되기 전에는 앞선 자리를 돌려준다. 그래서 서비스가 멈췄다가 늦게 뜨거나 처음 뜨면 다음 날을 기다리지 않고 바로 대조한다.
 */
public class ReconcileSchedule {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final LocalTime startTime;
    private final int offsetMinutes;

    /** @param startTime 하루 한 번 대조를 시작하는 한국 시각 */
    public ReconcileSchedule(LocalTime startTime, String tenantId) {
        this.startTime = startTime;
        this.offsetMinutes = Integer.parseInt(tenantId) % 60;
    }

    /** {@code now}에 끝나 있어야 하는 마지막 대조 */
    public ReconcileSlot current(CopyTarget target, OffsetDateTime now) {
        LocalDateTime shifted = now.atZoneSameInstant(KOREA).toLocalDateTime().minusMinutes(offsetMinutes);
        if (target == CopyTarget.POLICY) {
            return new ReconcileSlot(target, shifted.toLocalDate(), shifted.getHour());
        }
        return new ReconcileSlot(
                target, shifted.minusSeconds(startTime.toSecondOfDay()).toLocalDate(), 0);
    }
}
