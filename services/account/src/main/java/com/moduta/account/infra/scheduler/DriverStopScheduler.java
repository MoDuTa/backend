package com.moduta.account.infra.scheduler;

import com.moduta.account.application.staff.RecheckDriverStop;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-25 배송기사 계정 중지 결과 재확인. 기동 직후부터 기한이 지난 작업을 회수한다. */
@Component
@RequiredArgsConstructor
public class DriverStopScheduler {
    private final RecheckDriverStop recheck;

    @Scheduled(fixedDelay = 1000)
    @SchedulerLock(name = "F-ACC-25", lockAtMostFor = "PT0.9S", lockAtLeastFor = "PT0.5S")
    public void run() {
        recheck.execute();
    }
}
