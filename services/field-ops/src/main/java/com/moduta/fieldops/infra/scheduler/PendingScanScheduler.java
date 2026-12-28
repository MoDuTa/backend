package com.moduta.fieldops.infra.scheduler;

import com.moduta.fieldops.application.scan.ReconcilePendingScans;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-FOP-11 1단계 미확정 QR 스캔 30초 주기 자동 확인 스케줄러(D-FOP-14). */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class PendingScanScheduler {
    private final ReconcilePendingScans reconcile;

    @Scheduled(fixedDelayString = "${moduta.field-ops.pending-scan-delay-ms:30000}")
    @SchedulerLock(name = "F-FOP-11:pending-scans", lockAtLeastFor = "15s", lockAtMostFor = "27s")
    public void run() {
        try {
            reconcile.execute();
        } catch (RuntimeException ex) {
            log.warn("미확정 QR 스캔 자동 확인 중단 {}", ex.getClass().getSimpleName());
        }
    }
}
