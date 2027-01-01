package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.watch.AssignLteFaults;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-20 단말 상태 감시(지자체 통신 장애와 LTE 이상). 5분마다 LTE가 끊긴 자전거를 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class AssignLteFaultsScheduler {

    private final AssignLteFaults assignLteFaults;

    @Scheduled(cron = "0 */5 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-20:lte-fault", lockAtLeastFor = "1m", lockAtMostFor = "270s")
    public void run() {
        assignLteFaults.execute();
    }
}
