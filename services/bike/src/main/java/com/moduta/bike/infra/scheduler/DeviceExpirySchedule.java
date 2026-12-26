package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.ExpireBikeKeys;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.common.persistence.DatabaseTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIK-03 10분마다 만료된 키를 자전거별로 정리한다. */
@Component
@RequiredArgsConstructor
public class DeviceExpirySchedule {
    private final ExpireBikeKeys expire;
    private final DeviceBindings bindings;
    private final DatabaseTime databaseTime;

    @Scheduled(fixedDelayString = "PT10M")
    @SchedulerLock(name = "F-BIK-03", lockAtMostFor = "9m")
    public void execute() {
        bindings.expiredBikes(databaseTime.now().atOffset(ZoneOffset.ofHours(9)))
                .forEach(expire::execute);
    }
}
