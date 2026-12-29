package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.field.ResendLongUnrecovered;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-24 현장 작업 반영(장기 미회수 변경 다시 보내기). 1분마다 다시 보낼 때가 된 자전거를 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ResendLongUnrecoveredScheduler {

    private final ResendLongUnrecovered resendLongUnrecovered;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-24", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        resendLongUnrecovered.execute();
    }
}
