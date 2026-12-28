package com.moduta.report.infra.scheduler;

import com.moduta.report.application.alert.RecheckPendingDecisions;
import com.moduta.report.application.alert.RecheckPendingIntakes;
import com.moduta.report.application.alert.SendTheftHoldRealerts;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RPT-09 도난 보류 신고 24시간 초과 재알림 및 10분 경과 PENDING 무인 재확인 스케줄러(D-RPT-17·20). */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class TheftHoldRealertScheduler {

    private final SendTheftHoldRealerts sendTheftHoldRealerts;
    private final RecheckPendingIntakes recheckPendingIntakes;
    private final RecheckPendingDecisions recheckPendingDecisions;

    @Scheduled(cron = "${moduta.report.realert-cron:0 */10 * * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RPT-09", lockAtMostFor = "9m", lockAtLeastFor = "1m")
    public void run() {
        RuntimeException firstFailure = null;
        firstFailure = runSafely("도난 보류 재알림", sendTheftHoldRealerts::execute, firstFailure);
        firstFailure = runSafely("접수 확인 중 재확인", recheckPendingIntakes::execute, firstFailure);
        firstFailure = runSafely("결정 확인 중 재확인", recheckPendingDecisions::execute, firstFailure);
        if (firstFailure != null) {
            throw firstFailure;
        }
    }

    private static @Nullable RuntimeException runSafely(
            String taskName, Runnable task, @Nullable RuntimeException firstFailure) {
        try {
            task.run();
            return firstFailure;
        } catch (RuntimeException e) {
            log.warn("F-RPT-09 주기 작업 중 오류 task={}", taskName, e);
            if (firstFailure == null) {
                return e;
            }
            firstFailure.addSuppressed(e);
            return firstFailure;
        }
    }
}
