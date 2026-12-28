package com.moduta.policy.infra.scheduler;

import com.moduta.policy.application.operating.ReconcileTenantClosures;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-POL-16 지자체 변경 반영과 정기 대조 */
@Component
@RequiredArgsConstructor
public class TenantClosureScheduler {
    private final ReconcileTenantClosures reconcile;

    @Scheduled(cron = "${moduta.policy.tenant-reconcile-cron:0 0 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-POL-16", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        reconcile.execute(ReconcileTenantClosures.Scope.DAILY);
    }
}
