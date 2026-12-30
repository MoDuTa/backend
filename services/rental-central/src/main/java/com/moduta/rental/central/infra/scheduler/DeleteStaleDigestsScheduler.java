package com.moduta.rental.central.infra.scheduler;

import com.moduta.rental.central.application.history.DeleteStaleDigests;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-RNT-34 중앙 이용 내역 반영(철거 전 3단계). 하루 한 번 인수 검증에서 남은 묶음을 지운다. */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class DeleteStaleDigestsScheduler {

    private final DeleteStaleDigests deleteStaleDigests;

    @Scheduled(cron = "${moduta.rental.handover-cleanup-cron:0 40 4 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-RNT-34:handover-cleanup", lockAtLeastFor = "1m", lockAtMostFor = "10m")
    public void run() {
        deleteStaleDigests.execute();
    }
}
