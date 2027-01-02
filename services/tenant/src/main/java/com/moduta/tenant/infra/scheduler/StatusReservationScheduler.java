package com.moduta.tenant.infra.scheduler;

import com.moduta.tenant.application.tenant.ApplyStatusReservations;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-TNT-19 운영 중지·종료 예정 적용 */
@Component
@RequiredArgsConstructor
public class StatusReservationScheduler {
    private final ApplyStatusReservations reservations;

    @Scheduled(fixedDelay = 1000)
    @SchedulerLock(name = "F-TNT-19", lockAtMostFor = "PT0.9S", lockAtLeastFor = "PT0.5S")
    public void run() {
        reservations.execute();
    }
}
