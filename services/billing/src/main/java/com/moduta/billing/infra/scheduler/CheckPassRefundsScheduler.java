package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.pass.CheckPassRefunds;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-21 미결 결제·환불 상태 확인(2단계 이용권 환불). 1분마다 확인할 이용권 환불을 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class CheckPassRefundsScheduler {

    private final CheckPassRefunds checkPassRefunds;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-21:pass-refund", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        checkPassRefunds.execute();
    }
}
