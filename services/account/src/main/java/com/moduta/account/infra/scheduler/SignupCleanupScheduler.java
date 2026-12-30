package com.moduta.account.infra.scheduler;

import com.moduta.account.application.signup.ExpireSignups;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-24 미완료 가입·만료 자료 정리 중 일반 가입 신청 정리 */
@Component
@RequiredArgsConstructor
public class SignupCleanupScheduler {
    private final ExpireSignups expire;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-24:signup")
    public void run() {
        expire.execute();
    }
}
