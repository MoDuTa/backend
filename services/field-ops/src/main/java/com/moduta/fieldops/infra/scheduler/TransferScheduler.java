package com.moduta.fieldops.infra.scheduler;

import com.moduta.fieldops.application.admin.RetryStationTransfers;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-FOP-09 자동 판단 주기에 맞춰 첫 스캔 처리로 미뤄진 이관을 재확인한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class TransferScheduler {
    private final RetryStationTransfers transfers;

    @Scheduled(cron = "0 */10 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-FOP-09:transfers", lockAtLeastFor = "1m", lockAtMostFor = "9m")
    public void run() {
        transfers.execute();
    }
}
