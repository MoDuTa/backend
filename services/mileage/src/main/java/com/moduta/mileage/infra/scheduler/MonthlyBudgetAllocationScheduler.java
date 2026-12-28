package com.moduta.mileage.infra.scheduler;

import com.moduta.mileage.application.budget.RunMonthlyBudgetAllocation;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-MIL-10 지자체 월 예산 자동 배정 스케줄러(매월 1일 00:00 KST + 1분 빠진 곳 채우기). */
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class MonthlyBudgetAllocationScheduler {

    private final RunMonthlyBudgetAllocation runMonthlyBudgetAllocation;

    @Scheduled(cron = "${moduta.mileage.monthly-allocation-cron:0 0 0 1 * *}", zone = "Asia/Seoul")
    @SchedulerLock(name = "F-MIL-10:monthly", lockAtMostFor = "30m", lockAtLeastFor = "1m")
    public void runOnFirstOfMonth() {
        runMonthlyBudgetAllocation.execute();
    }

    @Scheduled(fixedDelayString = "${moduta.mileage.allocation-backfill-delay:PT1M}")
    @SchedulerLock(name = "F-MIL-10:backfill", lockAtMostFor = "54s", lockAtLeastFor = "30s")
    public void backfillUnsavedTenants() {
        runMonthlyBudgetAllocation.execute();
    }
}
