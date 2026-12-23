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

    @Scheduled(fixedDelay = 10000, initialDelay = 10000)
    @SchedulerLock(name = "F-ACC-20", lockAtMostFor = "PT1M", lockAtLeastFor = "PT5S")
    public void synchronizeSessions() {
        sync.execute();
    }
}
