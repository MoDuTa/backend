package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.copy.SyncBlockedCopy;
import com.moduta.rental.regional.application.copy.dto.SyncBlockedCopyCommand;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-RNT-26 사본 갱신·대조(5단계). 사본 때문에 거절한 판정이 커밋되면, 응답을 늦추지 않게 다른 스레드에서 그 한 건을 원본에 묻는다. */
@Component
public class SyncBlockedCopyListener {

    private final SyncBlockedCopy syncBlockedCopy;
    private final TaskExecutor executor;

    public SyncBlockedCopyListener(
            SyncBlockedCopy syncBlockedCopy, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.syncBlockedCopy = syncBlockedCopy;
        this.executor = executor;
    }

    @TransactionalEventListener
    public void afterCommit(SyncBlockedCopyCommand command) {
        executor.execute(() -> syncBlockedCopy.execute(command));
    }
}
