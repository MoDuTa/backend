package com.moduta.settlement.infra.scheduler;

import com.moduta.settlement.application.closing.ConfirmMonthlySettlements;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-SET-03 월 정산 확정. 매일 02:00에 끝난 달 가운데 아직 끝내지 못한 달을 비교한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ConfirmMonthlySettlementsScheduler {

    private final ConfirmMonthlySettlements confirmMonthlySettlements;

    @Scheduled(cron = "${moduta.settlement.confirm-cron:0 0 2 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-SET-03", lockAtLeastFor = "1m", lockAtMostFor = "30m")
    public void run() {
        confirmMonthlySettlements.execute();
    }
}
