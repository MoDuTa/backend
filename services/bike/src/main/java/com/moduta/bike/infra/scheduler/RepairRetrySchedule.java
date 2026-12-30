package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.SubmitRepair;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIK-04 정비 결과 재확인. */
@Component
@RequiredArgsConstructor
public class RepairRetrySchedule {
    private final SubmitRepair repair;
    private final com.moduta.bike.application.RedeliverClear redeliver;

    @Scheduled(fixedDelayString = "PT1M")
    @SchedulerLock(name = "F-BIK-04-resend", lockAtMostFor = "PT5M")
    public void resend() {
        redeliver.execute();
    }

    @Scheduled(fixedDelayString = "PT1S")
    @SchedulerLock(name = "F-BIK-04-retry", lockAtMostFor = "PT5M")
    public void execute() {
        repair.retry();
    }
}
