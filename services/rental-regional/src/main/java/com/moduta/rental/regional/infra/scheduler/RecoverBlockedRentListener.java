package com.moduta.rental.regional.infra.scheduler;

import com.moduta.rental.regional.application.rent.RecoverBlockedRent;
import com.moduta.rental.regional.application.rent.dto.RecoverBlockedRentCommand;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/** F-RNT-01 자전거 대여(E1). 사전 조회를 거절한 응답을 늦추지 않게 다른 스레드에서 복구한다. */
@Slf4j
@Component
public class RecoverBlockedRentListener {

    private final RecoverBlockedRent recoverBlockedRent;
    private final TaskExecutor executor;

    public RecoverBlockedRentListener(
            RecoverBlockedRent recoverBlockedRent, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.recoverBlockedRent = recoverBlockedRent;
        this.executor = executor;
    }

    @TransactionalEventListener
    public void afterCommit(RecoverBlockedRentCommand command) {
        executor.execute(() -> {
            try {
                recoverBlockedRent.execute(command);
            } catch (RuntimeException e) {
                // 이용자가 다시 시도하면 또 부르므로 기록만 남긴다
                log.warn("막힌 대여의 복구를 요청하지 못했습니다: {}", command.blocker().number(), e);
            }
        });
    }
}
