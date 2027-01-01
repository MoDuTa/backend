package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.watch.RequestBeaconChecks;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-20 단말 상태 감시(비콘 이상 의심). 10분마다 최근 1시간의 잠금을 센다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RequestBeaconChecksScheduler {

    private final RequestBeaconChecks requestBeaconChecks;

    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-20:beacon-suspect", lockAtLeastFor = "1m", lockAtMostFor = "9m")
    public void run() {
        requestBeaconChecks.execute();
    }
}
