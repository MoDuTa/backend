package com.moduta.account.infra.scheduler;

import com.moduta.account.application.session.SyncSessions;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-20 세션·계정 상태 확인 부록 B.1 */
@Component
@RequiredArgsConstructor
public class SessionSyncScheduler {
    private final SyncSessions sync;
    private final com.moduta.account.application.staff.ReconcileAccountTenants tenants;

    /** F-ACC-23 지자체 상태 변경 반영. 이벤트 누락과 최초 활성 시각을 함께 대조한다. */
    @Scheduled(cron = "${moduta.account.tenant-cron:0 15 4 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-23", lockAtMostFor = "PT30M")
    public void reconcile() {
        tenants.execute(true);
    }

    @Scheduled(fixedDelay = 10000, initialDelay = 10000)
    @SchedulerLock(name = "F-ACC-20", lockAtMostFor = "PT9S", lockAtLeastFor = "PT5S")
    public void run() {
        sync.execute();
        tenants.execute(false);
    }
}
