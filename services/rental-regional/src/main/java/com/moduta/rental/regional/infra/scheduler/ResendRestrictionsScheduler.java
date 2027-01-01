package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.watch.ResendRestrictions;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-20 단말 상태 감시(반영되지 않은 요청). 1분마다 bike가 반영하지 않은 사용 제한 요청을 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ResendRestrictionsScheduler {

    private final ResendRestrictions resendRestrictions;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-20:resend", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        resendRestrictions.execute();
    }
}
