package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.copy.ReconcileCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-26 사본 갱신·대조(3·4단계). 1분마다 대조할 때가 됐는지 본다. 대조는 하루 한 번, 정책은 1시간마다(안)다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcileCopiesScheduler {

    private final ReconcileCopies reconcileCopies;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-26", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        reconcileCopies.execute();
    }
}
