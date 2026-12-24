package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.copy.ReconcilePolicyCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-14 이용권 상품 사본 갱신(3단계). 10분(안)마다 대조할 때가 됐는지 본다. 대조는 하루 한 번이다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcilePolicyCopiesScheduler {

    private final ReconcilePolicyCopies reconcilePolicyCopies;

    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-14", lockAtLeastFor = "1m", lockAtMostFor = "9m")
    public void run() {
        reconcilePolicyCopies.execute();
    }
}
