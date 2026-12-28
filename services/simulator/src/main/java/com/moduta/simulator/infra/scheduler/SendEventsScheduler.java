package com.moduta.simulator.infra.scheduler;

import com.moduta.simulator.application.device.ResendEvents;
import com.moduta.simulator.application.device.SendEvents;
import jakarta.annotation.PreDestroy;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * S1 사건 기록 보내기. 사건을 남긴 트랜잭션이 커밋되면 바로 보내고, 확인받지 못한 것은 1분마다 다시 보낸다.
 *
 * <p>바로 보내는 일은 따로 둔 스레드가 한다. 앱의 응답은 rental을 기다리지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "moduta.scheduler.enabled", matchIfMissing = true)
public class SendEventsScheduler {

    private static final int THREADS = 8;
    private static final int QUEUE = 1_000;

    private final SendEvents sendEvents;
    private final ResendEvents resendEvents;

    /** rental이 느려 줄이 차면 새 요청을 버린다. 사건은 저장되어 있어 1분 뒤 다시 보낸다. */
    private final ThreadPoolExecutor senders = new ThreadPoolExecutor(
            THREADS,
            THREADS,
            0,
            TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(QUEUE),
            Thread.ofPlatform().name("event-sender-", 0).factory(),
            new ThreadPoolExecutor.DiscardPolicy());

    @TransactionalEventListener
    public void afterCommit(SendEvents.Requested request) {
        senders.execute(() -> {
            try {
                sendEvents.execute(request.deviceId());
            } catch (RuntimeException e) {
                log.warn("가상 단말의 사건을 바로 보내지 못했습니다. 1분 뒤 다시 보냅니다. deviceId={}", request.deviceId(), e);
            }
        });
    }

    @Scheduled(cron = "0 * * * * *", zone = "Asia/Seoul")
    @SchedulerLock(name = "S1", lockAtLeastFor = "30s", lockAtMostFor = "54s")
    public void run() {
        resendEvents.execute();
    }

    @PreDestroy
    void stop() {
        senders.shutdown();
    }
}
