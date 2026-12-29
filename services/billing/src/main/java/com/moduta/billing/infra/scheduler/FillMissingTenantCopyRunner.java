package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.copy.FillMissingTenantCopy;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** F-BIL-22 4단계. 사본에 없는 지자체의 요청을 받으면 응답과 따로 바로 채운다. 요청이 거절로 되돌려져도 채워야 해서 커밋을 기다리지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class FillMissingTenantCopyRunner {

    private static final int THREADS = 2;
    private static final int QUEUE = 100;

    private final FillMissingTenantCopy fillMissingTenantCopy;

    /** tenant가 느려 줄이 차면 버린다. 시민이 다시 시도하면 그때 다시 묻는다. */
    private final ThreadPoolExecutor fillers = new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE),
            Thread.ofPlatform().name("tenant-copy-", 0).factory(),
            new ThreadPoolExecutor.AbortPolicy());

    @EventListener
    public void onRequested(FillMissingTenantCopy.Requested request) {
        try {
            fillers.execute(() -> fillMissingTenantCopy.execute(request.tenantId()));
        } catch (RejectedExecutionException e) {
            log.warn("지자체 사본을 채울 일이 밀려 이번 요청은 넘깁니다. tenantId={}", request.tenantId());
        }
    }

    @PreDestroy
    void stop() {
        fillers.shutdown();
    }
}
