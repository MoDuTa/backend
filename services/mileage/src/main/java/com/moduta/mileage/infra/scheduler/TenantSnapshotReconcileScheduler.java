package com.moduta.mileage.infra.scheduler;

import com.moduta.mileage.application.target.ReconcileTenantSnapshots;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-MIL-05 지자체 상태 사본 일일 대조 스케줄러(매일 03:30 KST). */
@Component
@RequiredArgsConstructor
public class TenantSnapshotReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(TenantSnapshotReconcileScheduler.class);

    private final ReconcileTenantSnapshots reconcileTenantSnapshots;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-MIL-05:tenant-reconcile", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runDailyReconcile() {
        int count = reconcileTenantSnapshots.execute();
        log.info("F-MIL-05 지자체 상태 사본 일일 대조 완료: confirmedTenants={}", count);
    }
}
