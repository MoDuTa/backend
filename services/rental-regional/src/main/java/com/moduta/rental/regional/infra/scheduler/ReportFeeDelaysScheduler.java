package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.fee.ReportFeeDelays;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-22 요금 처리 결과 반영(E3 반영 지연). 1분마다 오래 반영되지 않은 요금이 있는지 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReportFeeDelaysScheduler {

    private final ReportFeeDelays reportFeeDelays;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-22:delay", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        reportFeeDelays.execute();
    }
}
