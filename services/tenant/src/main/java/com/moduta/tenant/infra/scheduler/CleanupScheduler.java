package com.moduta.tenant.infra.scheduler;

import com.moduta.tenant.application.tenant.CheckCleanup;
import com.moduta.tenant.application.tenant.CollectCleanupEvidence;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-TNT-12 정리 확인. 정리 완료와 이후의 증빙 대조를 별도 회차에서 처리한다. */
@Component
@RequiredArgsConstructor
public class CleanupScheduler {
    private final CheckCleanup cleanup;
    private final CollectCleanupEvidence evidence;

    @Scheduled(cron = "${moduta.tenant.cleanup-check-cron}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-TNT-12:cleanup", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        cleanup.execute();
    }

    @Scheduled(cron = "${moduta.tenant.cutoff-verification-cron}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-TNT-12:cutoff", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void verify() {
        evidence.execute(null);
    }
}
