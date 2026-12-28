package com.moduta.policy.infra.scheduler;

import com.moduta.policy.application.notice.RetryNotices;
import com.moduta.policy.application.operating.ReconcileTenantClosures;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-POL-05·07·08·16 공지 회신이 없는 요청을 다시 확인한다. */
@Component
@RequiredArgsConstructor
public class NoticeRetryScheduler {
    private final RetryNotices retry;
    private final ReconcileTenantClosures closures;

    @Scheduled(fixedDelayString = "PT1M")
    @SchedulerLock(name = "F-POL-05:notice-retry", lockAtMostFor = "PT54S", lockAtLeastFor = "PT30S")
    public void run() {
        try {
            retry.execute();
        } finally {
            closures.execute(ReconcileTenantClosures.Scope.DUE);
        }
    }
}
