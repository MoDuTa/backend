package com.moduta.report.infra.scheduler;

import com.moduta.report.application.tenant.ReconcileTenantSnapshot;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RPT-08 지자체 상태 사본 하루 한 번 대조 스케줄러(API-TNT-29). */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class TenantSnapshotReconcileScheduler {

    private final ReconcileTenantSnapshot reconcileTenantSnapshot;

    @Scheduled(cron = "${moduta.report.tenant-reconcile-cron:0 15 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RPT-08", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void run() {
        reconcileTenantSnapshot.execute();
    }
}
