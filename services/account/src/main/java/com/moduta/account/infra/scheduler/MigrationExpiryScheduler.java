package com.moduta.account.infra.scheduler;

import com.moduta.account.application.signup.ExpireMigrations;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-24 미완료 가입·만료 자료 정리 중 미연결 이관 회원의 보관 만료 처리 */
@Component
@RequiredArgsConstructor
public class MigrationExpiryScheduler {
    private final ExpireMigrations expire;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-24:migrations")
    public void run() {
        expire.execute();
    }
}
