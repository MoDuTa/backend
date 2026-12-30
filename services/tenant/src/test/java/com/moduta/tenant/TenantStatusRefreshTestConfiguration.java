package com.moduta.tenant;

import com.moduta.common.testsupport.RedisTestConfiguration;
import java.util.concurrent.Phaser;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.core.task.TaskDecorator;
import org.springframework.test.context.event.AfterTestMethodEvent;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. 커밋 뒤의 원본 조회가 시험 DB 정리와 겹치지 않게 한다. */
@TestConfiguration(proxyBeanMethods = false)
@Import(RedisTestConfiguration.class)
class TenantStatusRefreshTestConfiguration implements TaskDecorator {
    // 시험 스레드 하나와 applicationTaskExecutor에 제출된 작업들을 함께 센다.
    private final Phaser pending = new Phaser(1);

    @Override
    public Runnable decorate(Runnable task) {
        pending.register();
        return () -> {
            try {
                task.run();
            } finally {
                pending.arriveAndDeregister();
            }
        };
    }

    // Spring의 시험 종료 이벤트는 SchemaCleaner.afterTestMethod보다 먼저 전달된다.
    @EventListener(AfterTestMethodEvent.class)
    void awaitRefresh() throws InterruptedException, TimeoutException {
        pending.awaitAdvanceInterruptibly(pending.arrive(), 10, TimeUnit.SECONDS);
    }
}
