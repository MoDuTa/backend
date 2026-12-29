package com.moduta.account.infra.scheduler;

import com.moduta.account.application.signup.ExpireLookupChallenges;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-24 만료 자료 정리 중 F-ACC-36 시민 아이디 찾기 문자 파기 */
@Component
@RequiredArgsConstructor
public class LookupChallengeScheduler {
    private final ExpireLookupChallenges expire;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-24:find-id")
    public void run() {
        expire.execute();
    }
}
