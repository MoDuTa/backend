package com.moduta.prediction.infra.scheduler;

import com.moduta.prediction.application.copy.ReconcileCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-PRD-07 대여소 사본 대조. 1분마다 대조할 때가 됐는지 본다. 대조는 하루 한 번이다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcileCopiesScheduler {

    private final ReconcileCopies reconcileCopies;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-PRD-07", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        reconcileCopies.execute();
    }
}
