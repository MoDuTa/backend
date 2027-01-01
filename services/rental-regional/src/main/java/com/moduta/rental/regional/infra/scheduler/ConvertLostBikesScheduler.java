package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.watch.ConvertLostBikes;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-20 단말 상태 감시(신호 끊김과 자동 분실). 1분마다 위치를 오래 모르는 자전거를 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ConvertLostBikesScheduler {

    private final ConvertLostBikes convertLostBikes;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-20:signal-lost", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        convertLostBikes.execute();
    }
}
