package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.pass.AlertStalePassUsages;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-15 이용권 사용 표시 해제(2단계). 하루 한 번 오래 남은 사용 표시를 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class AlertStalePassUsagesScheduler {

    private final AlertStalePassUsages alertStalePassUsages;

    @Scheduled(cron = "${moduta.billing.stale-usage-cron:0 0 9 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-15:stale-usage", lockAtLeastFor = "1m", lockAtMostFor = "10m")
    public void run() {
        alertStalePassUsages.execute();
    }
}
