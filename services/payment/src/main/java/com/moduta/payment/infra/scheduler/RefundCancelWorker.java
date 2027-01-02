package com.moduta.payment.infra.scheduler;

import com.moduta.common.core.log.LogContext;
import com.moduta.payment.application.refund.RequestRefundCancel;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * F-PAY-06 결제 환불의 카드 취소를 접수가 커밋되면 바로 보낸다.
 *
 * <p>따로 둔 스레드가 보내므로 billing의 응답은 결제 시뮬레이터를 기다리지 않고, 환불이 몰려도 시민의 결제 승인이 밀리지 않는다(기능명세서 부록 B.1).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class RefundCancelWorker {

    private static final int THREADS = 4;
    private static final int QUEUE = 1_000;

    private final RequestRefundCancel requestRefundCancel;

    /** 줄이 차면 새 요청을 버린다. 환불은 저장되어 있어 접수 1분 뒤 F-PAY-07이 요청한다. */
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE),
            Thread.ofPlatform().name("refund-cancel-", 0).factory(),
            new ThreadPoolExecutor.DiscardPolicy());

    @TransactionalEventListener
    public void afterCommit(RequestRefundCancel.Requested request) {
        // 이 줄까지는 billing의 요청을 처리하는 스레드다. 결제 시뮬레이터에도 원 요청의 번호를 보낸다(API 명세서 3장)
        @Nullable String requestId = LogContext.requestId();
        workers.execute(() -> {
            try {
                LogContext.put(LogContext.REQUEST_ID, requestId);
                requestRefundCancel.execute(request.refundId());
            } catch (RuntimeException e) {
                log.warn("환불의 카드 취소를 바로 요청하지 못했습니다. 1분 뒤 이어 합니다. refundId={}", request.refundId(), e);
            } finally {
                LogContext.clear();
            }
        });
    }

    @PreDestroy
    void stop() {
        workers.shutdown();
    }
}
