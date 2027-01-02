package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.succession.IssueWaitingSuccessions;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-23 이용권 승계(P1 승계 대기 발급). 1분(안)마다 발급할 수 있게 된 승계 대기를 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class IssueWaitingSuccessionsScheduler {

    private final IssueWaitingSuccessions issueWaitingSuccessions;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-23", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        issueWaitingSuccessions.execute();
    }
}
