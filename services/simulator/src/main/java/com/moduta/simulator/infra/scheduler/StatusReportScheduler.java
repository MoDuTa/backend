package com.moduta.simulator.infra.scheduler;

import com.moduta.simulator.application.device.LockArrivedBikes;
import com.moduta.simulator.application.device.SendDueStatusReports;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-SIM-10 상태 보고 보내기. 1분마다 도착한 자전거를 잠그고, 보고할 때가 된 가상 단말의 상태를 보낸다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class StatusReportScheduler {

    private final LockArrivedBikes lockArrivedBikes;
    private final SendDueStatusReports sendDueStatusReports;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-SIM-10", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        lockArrivedBikes.execute();
        sendDueStatusReports.execute();
    }
}
