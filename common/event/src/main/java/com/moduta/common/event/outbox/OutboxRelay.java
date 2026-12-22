package com.moduta.common.event.outbox;

import com.moduta.common.event.RetrySchedule;
import com.moduta.common.event.outbox.OutboxStore.Row;
import com.moduta.common.event.topic.TopicProperties;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.common.errors.RetriableException;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.util.RawValue;

/**
 * 아웃박스에 쌓인 이벤트를 Kafka로 보낸다(디렉터리 설계 4.12).
 *
 * <p>pod마다 돌고, 줄을 잠근 채 보내므로 같은 줄을 두 pod가 함께 보내지 않는다. 보낸 뒤 커밋하기 전에 죽으면 다시 보낼 수 있다. 중복은 받는 쪽이 거른다.
 */
final class OutboxRelay implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    /** 토픽이 실패한 뒤 나머지를 이어 보내는 시간(안). 회차를 시작한 때부터 세면 막힌 토픽을 기다리다 다 써 정상 토픽을 보내지 못한다. */
    private static final Duration AFTER_FAILURE = Duration.ofSeconds(10);

    private final OutboxStore store;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final JsonMapper json;
    private final OutboxProperties properties;
    private final RetrySchedule retries;
    private final boolean autoStartup;
    private final Counter failures;

    private volatile @Nullable ScheduledExecutorService worker;
    private volatile boolean isStopping;

    OutboxRelay(
            OutboxStore store,
            KafkaTemplate<String, String> kafka,
            TransactionTemplate transaction,
            Clock clock,
            JsonMapper json,
            OutboxProperties properties,
            TopicProperties topics,
            MeterRegistry meters) {
        this.store = store;
        this.kafka = kafka;
        this.transaction = transaction;
        this.clock = clock;
        this.json = json;
        this.properties = properties;
        this.retries = topics.retrySchedule();
        this.autoStartup = topics.autoStartup();
        this.failures = Counter.builder("moduta.outbox.failed")
                .description("재시도를 다 쓰고 보내지 못한 이벤트 수")
                .register(meters);
    }

    /**
     * 지금 보낼 수 있는 것을 모두 보낸다. 실패한 토픽은 다음 회차로 넘겨 다른 토픽의 이벤트가 밀리지 않게 한다.
     *
     * <p>실패한 토픽이 있으면 보낼 것이 남아도 회차를 끝낸다. 다른 토픽의 이벤트가 끊이지 않아도 실패한 토픽을 다시 해 보기 위해서다.
     */
    void relay() {
        Set<String> failedTopics = new HashSet<>();
        Instant lastFailedAt = clock.instant();
        boolean hasMore = true;
        while (hasMore && !isStopping) {
            int failedBefore = failedTopics.size();
            hasMore = Boolean.TRUE.equals(transaction.execute(status -> relayBatch(failedTopics)));
            if (failedTopics.size() > failedBefore) {
                lastFailedAt = clock.instant();
            } else if (!failedTopics.isEmpty() && !clock.instant().isBefore(lastFailedAt.plus(AFTER_FAILURE))) {
                return;
            }
        }
    }

    /**
     * 토픽과 메시지 키마다 맨 앞 한 줄씩 보낸다.
     *
     * @param failedTopics 이번 회차에 실패한 토픽. 새로 실패한 토픽을 더한다
     * @return 이어서 더 볼 것이 있는지
     */
    private boolean relayBatch(Set<String> failedTopics) {
        List<Row> rows = store.lockDue(clock.instant(), failedTopics, properties.batchSize());
        Map<Row, CompletableFuture<?>> sending = new LinkedHashMap<>();
        for (Row row : rows) {
            try {
                sending.put(row, kafka.send(row.topic(), row.messageKey(), envelope(row)));
            } catch (RuntimeException e) {
                // 토픽이 없거나 브로커에 닿지 못하면 제한 시간을 다 쓴다. 줄을 오래 잠그지 않게 이 묶음은 여기서 끝낸다
                retryLater(row, e);
                failedTopics.add(row.topic());
                break;
            }
        }
        kafka.flush();
        List<UUID> sent = new ArrayList<>();
        for (Map.Entry<Row, CompletableFuture<?>> entry : sending.entrySet()) {
            try {
                entry.getValue().get();
                sent.add(entry.getKey().eventId());
            } catch (ExecutionException e) {
                retryLater(entry.getKey(), e.getCause());
                failedTopics.add(entry.getKey().topic());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("이벤트를 보내다가 멈췄습니다", e);
            }
        }
        if (!sent.isEmpty()) {
            store.markSent(sent, clock.instant());
        }
        return !rows.isEmpty();
    }

    /** 브로커에 닿지 못하거나 토픽이 아직 없는 것처럼 기다리면 풀리는 실패인지. 횟수를 다 써도 포기하지 않고 마지막 간격으로 계속 다시 보낸다. */
    private static boolean isTemporary(@Nullable Throwable cause) {
        for (Throwable e = cause; e != null; e = e.getCause()) {
            if (e instanceof RetriableException) {
                return true;
            }
        }
        return false;
    }

    private void retryLater(Row row, @Nullable Throwable cause) {
        int retry = row.attemptCount() + 1;
        if (retry > RetrySchedule.MAX_RETRIES && !isTemporary(cause)) {
            store.markFailed(row.eventId());
            failures.increment();
            log.error(
                    "이벤트를 보내지 못했습니다. 원인을 고친 뒤 OutboxResendApplication으로 다시 보내야 합니다: {} {} {}",
                    row.eventType(),
                    row.eventId(),
                    row.topic(),
                    cause);
            return;
        }
        store.postpone(row.eventId(), clock.instant().plus(retries.delay(retry)));
        log.warn("이벤트를 보내지 못해 다시 보냅니다({}번째): {} {} {}", retry, row.eventType(), row.eventId(), row.topic(), cause);
    }

    private String envelope(Row row) {
        ObjectNode envelope = json.createObjectNode();
        envelope.put("eventId", row.eventId().toString());
        envelope.put("eventType", row.eventType());
        envelope.put("schemaVersion", row.schemaVersion());
        envelope.put(
                "occurredAt",
                DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(row.occurredAt().atZone(clock.getZone())));
        envelope.put("tenantId", row.tenantId());
        envelope.putRawValue("payload", new RawValue(row.payload()));
        return json.writeValueAsString(envelope);
    }

    @Override
    public void start() {
        isStopping = false;
        ScheduledExecutorService started = Executors.newSingleThreadScheduledExecutor(
                Thread.ofPlatform().name("outbox-relay").daemon().factory());
        long interval = properties.pollInterval().toMillis();
        var unused = started.scheduleWithFixedDelay(this::relaySafely, interval, interval, TimeUnit.MILLISECONDS);
        worker = started;
    }

    /** 예외가 새면 예약이 끊긴다. DB가 잠깐 안 되는 때에도 다음 회차는 돈다. */
    private void relaySafely() {
        try {
            relay();
        } catch (Throwable e) {
            log.error("아웃박스를 읽거나 고치지 못했습니다. 다음 회차에 다시 합니다", e);
        }
    }

    @Override
    public void stop() {
        isStopping = true;
        ScheduledExecutorService running = worker;
        worker = null;
        if (running == null) {
            return;
        }
        running.shutdown();
        try {
            if (!running.awaitTermination(10, TimeUnit.SECONDS)) {
                running.shutdownNow();
            }
        } catch (InterruptedException e) {
            running.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public boolean isRunning() {
        return worker != null;
    }

    @Override
    public boolean isAutoStartup() {
        return autoStartup;
    }

    /** 토픽을 만든 뒤에 시작하고, 이벤트를 받는 컨테이너가 멈춘 뒤에 멈춘다(디렉터리 설계 7.8). */
    @Override
    public int getPhase() {
        return 1;
    }
}
