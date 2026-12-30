package com.moduta.billing.infra.scheduler;

import com.moduta.common.core.log.LogContext;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;

/**
 * 결제 생성의 답을 받지 못한 원 업무를 응답과 따로 1초, 2초, 4초(안) 뒤에 같은 번호로 다시 요청한다(D-BIL-24).
 *
 * <p>그래도 받지 못하거나 서버가 멈추면 원 업무는 확인 중으로 남고, 시민이 같은 요청을 다시 보내거나 F-BIL-21이 확인할 때 잇는다.
 */
@Slf4j
class PaymentRetries {

    static final List<Duration> DELAYS = List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));

    private static final int THREADS = 8;
    private static final int MAX_SOURCES = 1_000;

    /** 원 업무 번호로 결제 생성을 다시 요청하고, 더 요청하지 않아도 되면 참 */
    private final Predicate<String> request;

    private final ScheduledExecutorService executor;

    /** 다시 요청하고 있는 원 업무. 시민이 같은 요청을 되풀이해도 한 벌만 돌린다. */
    private final Set<String> retrying = ConcurrentHashMap.newKeySet();

    PaymentRetries(Predicate<String> request, ScheduledExecutorService executor) {
        this.request = request;
        this.executor = executor;
    }

    /** payment가 오래 멈춰 쌓이면 새 원 업무는 다시 요청하지 않는다. 원 업무는 저장되어 있다. */
    void start(String sourceId) {
        if (retrying.size() >= MAX_SOURCES) {
            log.warn("결제 생성을 다시 요청할 것이 밀려 받지 않았습니다. 확인 중으로 남습니다. sourceId={}", sourceId);
        } else if (retrying.add(sourceId)) {
            schedule(sourceId, 0);
        }
    }

    void stop() {
        executor.shutdownNow();
    }

    private void schedule(String sourceId, int attempt) {
        if (attempt >= DELAYS.size()) {
            retrying.remove(sourceId);
            log.warn("결제 생성을 {}번 다시 요청해도 답을 받지 못했습니다. 확인 중으로 남습니다. sourceId={}", DELAYS.size(), sourceId);
            return;
        }
        var unused = executor.schedule(
                () -> {
                    if (isConfirmed(sourceId)) {
                        retrying.remove(sourceId);
                    } else {
                        schedule(sourceId, attempt + 1);
                    }
                },
                DELAYS.get(attempt).toMillis(),
                TimeUnit.MILLISECONDS);
    }

    private boolean isConfirmed(String sourceId) {
        try {
            return request.test(sourceId);
        } catch (RuntimeException e) {
            log.warn("결제 생성을 다시 요청하지 못했습니다. sourceId={}", sourceId, e);
            return false;
        } finally {
            LogContext.clear();
        }
    }

    static ScheduledExecutorService createExecutor(String threadName) {
        return new ScheduledThreadPoolExecutor(
                THREADS, Thread.ofPlatform().name(threadName, 0).factory(), new ThreadPoolExecutor.DiscardPolicy());
    }
}
