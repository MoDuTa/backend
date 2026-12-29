package com.moduta.account.infra.scheduler;

import com.moduta.account.application.staff.ReconcileAccountTenants;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

/** F-ACC-23 지자체 상태 변경 반영. Tenant 응답 대기가 F-ACC-20의 실행 스레드와 잠금을 점유하지 않는다. */
@Component
@RequiredArgsConstructor
public class TenantReconciliationScheduler {
    private final ReconcileAccountTenants tenants;

    @Bean(defaultCandidate = false)
    static ThreadPoolTaskScheduler tenantReconciliationTimer() {
        var timer = new ThreadPoolTaskScheduler();
        timer.setThreadNamePrefix("account-tenant-");
        return timer;
    }

    @Scheduled(
            scheduler = "tenantReconciliationTimer",
            cron = "${moduta.account.tenant-cron:0 15 4 * * *}",
            zone = "Asia/Seoul")
    @SchedulerLock(name = "F-ACC-23", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void reconcile() {
        tenants.execute(true);
    }

    @Scheduled(scheduler = "tenantReconciliationTimer", fixedDelay = 10000, initialDelay = 10000)
    @SchedulerLock(name = "F-ACC-23:retry", lockAtMostFor = "PT10M", lockAtLeastFor = "PT5S")
    public void retry() {
        tenants.execute(false);
    }
}
