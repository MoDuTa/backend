package com.moduta.simulator.infra.scheduler;

import com.moduta.simulator.application.device.DeleteExpiredRecords;
import com.moduta.simulator.application.device.ReconcileCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-SIM-11 자산 사본 반영(5단계). 1분마다 대조할 때가 된 지자체를 찾는다. 지자체마다 하루 한 번이다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcileCopiesScheduler {

    private final ReconcileCopies reconcileCopies;
    private final DeleteExpiredRecords deleteExpiredRecords;

    /** 보존 기간이 지난 기록은 따로 주기를 두지 않고 대조한 날에 함께 지운다(ERD 6장). */
    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-SIM-11", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        if (reconcileCopies.execute() > 0) {
            deleteExpiredRecords.execute();
        }
    }
}
