package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.notice.RequestClosureNotices;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(2단계). 1분(안)마다 남은 알림 작업을 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RequestClosureNoticesScheduler {

    private final RequestClosureNotices requestClosureNotices;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-22:closure-notice", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        requestClosureNotices.execute();
    }
}
