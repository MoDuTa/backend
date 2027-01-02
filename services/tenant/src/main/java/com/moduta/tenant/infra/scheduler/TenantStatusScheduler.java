package com.moduta.tenant.infra.scheduler;

import com.moduta.tenant.application.tenant.RefreshTenantStatus;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. 등록 트랜잭션이 커밋된 뒤 별도 스레드에서 원본을 읽는다. */
@Component
public class TenantStatusScheduler {
    private final RefreshTenantStatus refresh;
    private final TaskExecutor executor;

    public TenantStatusScheduler(
            RefreshTenantStatus refresh, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.refresh = refresh;
        this.executor = executor;
    }

    @TransactionalEventListener
    public void afterCommit(RefreshTenantStatus.Changed change) {
        executor.execute(() -> refresh.execute(change.tenantId()));
    }

    @Scheduled(fixedDelayString = "#{@statusRefreshTiming.interval()}")
    @SchedulerLock(
            name = "F-TNT-13",
            lockAtMostFor = "#{@statusRefreshTiming.lockAtMostFor()}",
            lockAtLeastFor = "#{@statusRefreshTiming.lockAtLeastFor()}")
    public void run() {
        refresh.execute(null);
    }
}
