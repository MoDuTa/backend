package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.ride.ConvertOverdueRentals;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-18 연체·도난 전환. 1분마다 기한이 다가오거나 지난 대여를 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ConvertOverdueRentalsScheduler {

    private final ConvertOverdueRentals convertOverdueRentals;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-18", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        convertOverdueRentals.execute();
    }
}
