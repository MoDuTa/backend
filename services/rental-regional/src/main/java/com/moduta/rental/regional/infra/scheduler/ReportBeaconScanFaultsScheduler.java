package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.watch.ReportBeaconScanFaults;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-20 단말 상태 감시(단말 비콘 인식 이상). 하루 한 번 사본 대조(F-RNT-26)보다 뒤에 전날의 잠금을 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReportBeaconScanFaultsScheduler {

    private final ReportBeaconScanFaults reportBeaconScanFaults;

    @Scheduled(cron = "${moduta.rental.beacon-scan-fault-cron:0 0 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-20:beacon-scan-fault", lockAtLeastFor = "1m", lockAtMostFor = "30m")
    public void run() {
        reportBeaconScanFaults.execute();
    }
}
