package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.ReconcileTenantStatus;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIK-10 재기동 때와 매일 한 번 관할 원본을 대조한다. */
@Component
@RequiredArgsConstructor
public class BikeTenantStatusSchedule {
    private final ReconcileTenantStatus reconcile;

    @Scheduled(fixedDelayString = "P1D")
    @SchedulerLock(name = "F-BIK-10", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void reconcile() {
        reconcile.execute(true);
    }
}
