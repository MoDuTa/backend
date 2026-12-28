package com.moduta.fieldops.infra.scheduler;

import com.moduta.fieldops.application.copy.ReconcileCopies;
import com.moduta.fieldops.application.copy.ReconcileTenantSnapshot;
import com.moduta.fieldops.domain.copy.CopyTarget;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-FOP-11 센터·기사·대여소·지자체 사본 일일 대조. 한 원본이 중단돼도 다른 원본은 독립적으로 계속한다. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class CopyScheduler {
    private final ReconcileCopies reconcile;
    private final ReconcileTenantSnapshot reconcileTenant;

    @Scheduled(cron = "${moduta.field-ops.copy-cron:0 0 3 * * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-FOP-11:copies")
    public void run() {
        for (var target : CopyTarget.values()) {
            try {
                reconcile.execute(target);
            } catch (RuntimeException ex) {
                log.warn("사본 대조 중단 {} {}", target, ex.getClass().getSimpleName());
            }
        }
        try {
            reconcileTenant.execute();
        } catch (RuntimeException ex) {
            log.warn("사본 대조 중단 TENANT {}", ex.getClass().getSimpleName());
        }
    }
}
