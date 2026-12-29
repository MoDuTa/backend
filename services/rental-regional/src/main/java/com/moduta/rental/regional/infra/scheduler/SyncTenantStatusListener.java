package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.copy.SyncTenantStatus;
import com.moduta.rental.regional.application.copy.dto.SyncTenantStatusCommand;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-RNT-26 사본 갱신·대조(4단계). 종료를 아직 반영하지 못했다고 답하면, 응답을 늦추지 않게 다른 스레드에서 tenant와 맞춘다. */
@Component
public class SyncTenantStatusListener {

    private final SyncTenantStatus syncTenantStatus;
    private final TaskExecutor executor;

    public SyncTenantStatusListener(
            SyncTenantStatus syncTenantStatus, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.syncTenantStatus = syncTenantStatus;
        this.executor = executor;
    }

    @TransactionalEventListener
    public void afterCommit(SyncTenantStatusCommand command) {
        executor.execute(() -> syncTenantStatus.execute(command));
    }
}
