package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.charge.CheckDiffRefunds;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-21 미결 결제·환불 상태 확인(3단계 차액 환불). 1분마다 요청하거나 확인할 차액 환불을 찾는다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class CheckDiffRefundsScheduler {

    private final CheckDiffRefunds checkDiffRefunds;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-21:diff-refund", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        checkDiffRefunds.execute();
    }
}
