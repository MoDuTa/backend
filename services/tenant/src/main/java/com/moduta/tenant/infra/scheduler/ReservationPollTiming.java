package com.moduta.tenant.infra.scheduler;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** F-TNT-19 운영 중지·종료 예정 적용. 확인 간격과 공통 규격 10장의 잠금 시간을 함께 정한다. */
@Component
public record ReservationPollTiming(Duration interval) {
    public ReservationPollTiming(@Value("${moduta.tenant.reservation-poll-interval:1s}") Duration interval) {
        // PostgreSQL 잠금은 밀리초 단위이고, 주기의 0.9배 규칙은 1시간 이하에 적용한다.
        if (interval.compareTo(Duration.ofMillis(2)) < 0 || interval.compareTo(Duration.ofHours(1)) > 0)
            throw new IllegalArgumentException("moduta.tenant.reservation-poll-interval은 2ms 이상 1h 이하여야 합니다.");
        this.interval = interval;
    }

    public Duration lockAtMostFor() {
        return interval.multipliedBy(9).dividedBy(10);
    }

    public Duration lockAtLeastFor() {
        var half = interval.dividedBy(2);
        return half.compareTo(Duration.ofMinutes(1)) > 0 ? Duration.ofMinutes(1) : half;
    }
}
