package com.moduta.account.infra.scheduler;

import com.moduta.account.application.signup.ExpireDetachedChallenges;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-ACC-24 미완료 가입·만료 자료 정리 중 계정과 분리한 문자 한도 기록 정리 */
@Component
@RequiredArgsConstructor
public class DetachedChallengeScheduler {
    private final ExpireDetachedChallenges expire;

    @Scheduled(cron = "0 0 * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-24:detached-challenges")
    public void run() {
        expire.execute();
    }
}
