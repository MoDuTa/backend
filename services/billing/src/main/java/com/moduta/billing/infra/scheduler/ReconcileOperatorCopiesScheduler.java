package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.opscase.ReconcileOperatorCopies;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIL-21 미결 결제·환불 상태 확인(하루 한 번 대조). 청구 담당 계정의 상태를 account와 맞춘다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class ReconcileOperatorCopiesScheduler {

    private final ReconcileOperatorCopies reconcileOperatorCopies;

    @Scheduled(cron = "${moduta.billing.operator-copy-cron:0 0 4 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-BIL-21:operator-copy", lockAtLeastFor = "1m", lockAtMostFor = "30m")
    public void run() {
        reconcileOperatorCopies.execute();
    }
}
