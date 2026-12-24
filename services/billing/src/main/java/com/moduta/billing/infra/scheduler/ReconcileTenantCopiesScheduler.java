package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.copy.ReconcileTenantCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(4단계). 하루 한 번 대조한다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcileTenantCopiesScheduler {

    private final ReconcileTenantCopies reconcileTenantCopies;

    @Scheduled(cron = "${moduta.billing.tenant-copy-cron:0 30 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-22:tenant-copy", lockAtLeastFor = "1m", lockAtMostFor = "30m")
    public void run() {
        reconcileTenantCopies.execute();
    }
}
