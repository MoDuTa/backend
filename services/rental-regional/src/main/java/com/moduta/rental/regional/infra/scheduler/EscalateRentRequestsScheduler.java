package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.rent.EscalateRentRequests;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-19 결과 확인 중 관리자 이관. 1분마다 결과가 정해지지 않은 대여 요청을 본다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class EscalateRentRequestsScheduler {

    private final EscalateRentRequests escalateRentRequests;

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-19", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        escalateRentRequests.execute();
    }
}
