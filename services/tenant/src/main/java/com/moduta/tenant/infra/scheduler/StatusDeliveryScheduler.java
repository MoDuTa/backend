package com.moduta.tenant.infra.scheduler;

import com.moduta.tenant.application.tenant.RequestTeardownResult;
import com.moduta.tenant.application.tenant.RetryStatusDelivery;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-TNT-20 지역 대여 사본 저장 확인. 재전송 시점과 예정 경보 기한을 따로 확인한다. */
@Component
@RequiredArgsConstructor
public class StatusDeliveryScheduler {
    private final RetryStatusDelivery retry;
    private final RequestTeardownResult teardown;

    @Scheduled(fixedDelayString = "${moduta.tenant.delivery-poll-interval:5s}")
    @SchedulerLock(name = "F-TNT-20", lockAtMostFor = "PT4.5S", lockAtLeastFor = "PT2.5S")
    public void run() {
        retry.execute();
        teardown.execute();
    }
}
