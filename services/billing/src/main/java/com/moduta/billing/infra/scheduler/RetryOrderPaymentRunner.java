package com.moduta.billing.infra.scheduler;

import com.moduta.billing.application.pass.RequestOrderPayment;
import com.moduta.common.core.log.LogContext;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * F-BIL-02 E3. 결제 생성의 답을 받지 못한 주문을 응답과 따로 1초, 2초, 4초(안) 뒤에 같은 번호로 다시 요청한다.
 *
 * <p>그래도 받지 못하거나 서버가 멈추면 주문은 결제 대기로 남고, 시민이 같은 요청을 다시 보내거나 F-BIL-21이 확인할 때 잇는다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RetryOrderPaymentRunner {

    static final List<Duration> DELAYS = List.of(Duration.ofSeconds(1), Duration.ofSeconds(2), Duration.ofSeconds(4));

    private static final int THREADS = 8;
    private static final int MAX_ORDERS = 1_000;

    private final RequestOrderPayment requestOrderPayment;
    private final ScheduledExecutorService retries;

    /** 다시 요청하고 있는 주문. 시민이 같은 요청을 되풀이해도 한 벌만 돌린다. */
    private final Set<String> retrying = ConcurrentHashMap.newKeySet();

    @Autowired
    public RetryOrderPaymentRunner(RequestOrderPayment requestOrderPayment) {
        this(requestOrderPayment, createExecutor());
    }

    RetryOrderPaymentRunner(RequestOrderPayment requestOrderPayment, ScheduledExecutorService retries) {
        this.requestOrderPayment = requestOrderPayment;
        this.retries = retries;
    }

    /** payment가 오래 멈춰 쌓이면 새 주문은 다시 요청하지 않는다. 주문은 저장되어 있다. */
    @EventListener
    public void onUnconfirmed(RequestOrderPayment.Unconfirmed order) {
        if (retrying.size() >= MAX_ORDERS) {
            log.warn("결제 생성을 다시 요청할 주문이 밀려 받지 않았습니다. 주문은 결제 대기로 남습니다. orderId={}", order.orderId());
        } else if (retrying.add(order.orderId())) {
            schedule(order.orderId(), 0);
        }
    }

    private void schedule(String orderId, int attempt) {
        if (attempt >= DELAYS.size()) {
            retrying.remove(orderId);
            log.warn("결제 생성을 {}번 다시 요청해도 답을 받지 못했습니다. 주문은 결제 대기로 남습니다. orderId={}", DELAYS.size(), orderId);
            return;
        }
        var unused = retries.schedule(
                () -> {
                    if (isConfirmed(orderId)) {
                        retrying.remove(orderId);
                    } else {
                        schedule(orderId, attempt + 1);
                    }
                },
                DELAYS.get(attempt).toMillis(),
                TimeUnit.MILLISECONDS);
    }

    private boolean isConfirmed(String orderId) {
        try {
            return requestOrderPayment.execute(orderId);
        } catch (RuntimeException e) {
            log.warn("결제 생성을 다시 요청하지 못했습니다. orderId={}", orderId, e);
            return false;
        } finally {
            LogContext.clear();
        }
    }

    @PreDestroy
    void stop() {
        retries.shutdownNow();
    }

    private static ScheduledExecutorService createExecutor() {
        return new ScheduledThreadPoolExecutor(
                THREADS,
                Thread.ofPlatform().name("order-payment-", 0).factory(),
                new ThreadPoolExecutor.DiscardPolicy());
    }
}
