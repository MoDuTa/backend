package com.moduta.account.infra.scheduler;

import com.moduta.account.application.withdrawal.RecheckWithdrawals;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-26 시민 탈퇴 결과 재확인 */
@Component
@RequiredArgsConstructor
public class WithdrawalScheduler {
    private final RecheckWithdrawals recheck;

    @Scheduled(fixedRate = 60000)
    @SchedulerLock(name = "F-ACC-26")
    public void run() {
        recheck.execute();
    }
}
