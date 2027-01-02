package com.moduta.tenant.infra.scheduler;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.format.annotation.DurationFormat.Unit;
import org.springframework.format.datetime.standard.DurationFormatterUtils;

/** F-TNT-13·19·20 지자체 상태 갱신·예약 적용·사본 저장 확인의 주기와 공통 규격 10장의 잠금 시간. */
@Configuration(proxyBeanMethods = false)
public class TenantScheduleConfiguration {
    public record Timing(Duration interval, Duration lockAtMostFor, Duration lockAtLeastFor) {}

    @Bean
    Timing reservationPollTiming(@Value("${moduta.tenant.reservation-poll-interval:1s}") Duration interval) {
        if (!supportsLockCalculation(interval))
            throw new IllegalArgumentException("moduta.tenant.reservation-poll-interval은 2ms 이상 1h 이하여야 합니다.");
        return timing(interval, interval);
    }

    @Bean
    @Lazy
    Timing statusRefreshTiming(@Value("${moduta.tenant.status-refresh-interval}") String interval) {
        return existingTiming(interval, Duration.ofMinutes(1));
    }

    @Bean
    @Lazy
    Timing deliveryPollTiming(@Value("${moduta.tenant.delivery-poll-interval:5s}") String interval) {
        return existingTiming(interval, Duration.ofSeconds(5));
    }

    private static Timing existingTiming(String value, Duration defaultInterval) {
        // 기존 @Scheduled와 같은 형식으로 읽고, 계산 범위 밖에서는 주기는 그대로 두고 기존 잠금 시간을 유지한다.
        var interval = DurationFormatterUtils.detectAndParse(value, Unit.MILLIS);
        return timing(interval, supportsLockCalculation(interval) ? interval : defaultInterval);
    }

    private static boolean supportsLockCalculation(Duration interval) {
        // PostgreSQL 잠금은 밀리초 단위이고, 주기의 0.9배 규칙은 1시간 이하에 적용한다.
        return interval.compareTo(Duration.ofMillis(2)) >= 0 && interval.compareTo(Duration.ofHours(1)) <= 0;
    }

    private static Timing timing(Duration interval, Duration lockInterval) {
        var half = lockInterval.dividedBy(2);
        var minimum = half.compareTo(Duration.ofMinutes(1)) > 0 ? Duration.ofMinutes(1) : half;
        return new Timing(interval, lockInterval.multipliedBy(9).dividedBy(10), minimum);
    }
}
