package com.moduta.notification.infra.scheduler;

import com.moduta.notification.application.push.DispatchPush;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-NTF-03 알림 저장 및 전송. 잠금이 끝나도 전달 단위 선점으로 중복을 막는다. */
@Component
@ConditionalOnProperty(name = "moduta.notification.push.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PushScheduler {
    private final DispatchPush dispatch;

    @Scheduled(fixedDelay = 1000)
    @SchedulerLock(name = "F-NTF-03:push", lockAtMostFor = "PT0.9S", lockAtLeastFor = "PT0.5S")
    public void run() {
        dispatch.execute();
    }
}
