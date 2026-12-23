package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.copy.CheckDelayedTenantStatus;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-28 지자체 상태 변경 반영(7단계). 1분(안)마다 적용 확정이 늦은 예정이 있는지 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class CheckDelayedTenantStatusScheduler {

    private final CheckDelayedTenantStatus checkDelayedTenantStatus;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-28", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        checkDelayedTenantStatus.execute();
    }
}
