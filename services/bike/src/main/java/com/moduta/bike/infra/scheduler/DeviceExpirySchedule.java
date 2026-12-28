package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.ExpireBikeKeyBatch;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIK-03 10분마다 만료된 키를 자전거별로 정리한다. */
@Component
@RequiredArgsConstructor
public class DeviceExpirySchedule {
    private final ExpireBikeKeyBatch batch;

    @Scheduled(fixedDelayString = "PT10M")
    @SchedulerLock(name = "F-BIK-03", lockAtMostFor = "9m", lockAtLeastFor = "1m")
    public void execute() {
        batch.execute();
    }
}
