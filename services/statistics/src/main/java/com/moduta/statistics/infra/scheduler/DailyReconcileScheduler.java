package com.moduta.statistics.infra.scheduler;

import com.moduta.statistics.application.recon.ReconcileDailyUsage;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-STT-04 일 1회 실제 기록 대조·보정 및 보관 기간 정리 스케줄러(매일 02:00 KST, D-STT-16·17). */
@Component
@RequiredArgsConstructor
public class DailyReconcileScheduler {

    private static final Logger log = LoggerFactory.getLogger(DailyReconcileScheduler.class);

    private final ReconcileDailyUsage reconcileDailyUsage;

    @Scheduled(cron = "${moduta.statistics.reconcile-cron:0 0 2 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-STT-04", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runDailyReconcile() {
        int respondedTenants = reconcileDailyUsage.execute();
        log.info("F-STT-04 일일 대조 완료: respondedTenants={}", respondedTenants);
    }
}
