package com.moduta.mileage.infra.scheduler;

import com.moduta.mileage.application.earn.ReconcileDailyEarns;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-MIL-05 사본 대조 및 F-MIL-12 적립 대조 통합 일일 스케줄러(매일 03:30 KST). */
@Component
@RequiredArgsConstructor
public class EarnReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(EarnReconcileScheduler.class);

    private final ReconcileDailyEarns reconcileDailyEarns;

    @Scheduled(cron = "0 30 3 * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-MIL-12:earn-reconcile", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runDailyEarnReconcile() {
        int count = reconcileDailyEarns.execute();
        log.info("F-MIL-12 일일 적립 대조 완료: succeededTenants={}", count);
    }
}
