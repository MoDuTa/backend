package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.fee.ResendUnsettledFees;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-22 요금 처리 결과 반영(E3 다시 보내기). 1분마다 다시 보낼 때가 된 요금을 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ResendUnsettledFeesScheduler {

    private final ResendUnsettledFees resendUnsettledFees;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-22:resend", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        resendUnsettledFees.execute();
    }
}
