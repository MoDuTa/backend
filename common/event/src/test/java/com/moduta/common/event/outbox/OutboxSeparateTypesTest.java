package com.moduta.common.event.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.moduta.common.event.EventType;
import com.moduta.common.event.probe.EventTestApplication;
import com.moduta.common.event.probe.EventTestApplication.Probe;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.testsupport.IntegrationTest;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 종류를 정해 전용 스레드로 보내는 서비스. 설정이 없는 서비스는 {@link OutboxTest}가 본다. Kafka는 흉내 낸다. */
@IntegrationTest
@SpringBootTest(
        classes = EventTestApplication.class,
        properties = {
            "moduta.service-name=billing",
            "moduta.scope=CENTRAL",
            "moduta.outbox.enabled=true",
            "moduta.outbox.topics=probed,urgent",
            "moduta.outbox.poll-interval=20ms",
            "moduta.outbox.separate-types=EV-PRB-02"
        })
class OutboxSeparateTypesTest {

    private static final EventType<Probe> BULK = EventTestApplication.PROBED;
    private static final EventType<Probe> URGENT = EventTestApplication.URGENT;

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    /** 보낸 메시지의 키 */
    private final List<String> sent = new CopyOnWriteArrayList<>();

    /** Kafka에 보낸 뒤 답을 기다리는 것. 두 스레드가 프로듀서 하나를 함께 쓴다. */
    private final List<CompletableFuture<?>> inFlight = new CopyOnWriteArrayList<>();

    /** 메시지 키를 받아 Kafka의 답을 준다. */
    private volatile Function<String, CompletableFuture<SendResult<String, String>>> reply;

    @BeforeEach
    void acceptEverything() {
        reply = key -> CompletableFuture.completedFuture(null);
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            sent.add(call.getArgument(1));
            CompletableFuture<SendResult<String, String>> result = reply.apply(call.getArgument(1));
            inFlight.add(result);
            return result;
        });
        // 진짜 프로듀서처럼 다른 스레드가 보낸 것까지 모두 끝날 때까지 기다린다
        doAnswer(call -> {
                    CompletableFuture.allOf(inFlight.toArray(CompletableFuture[]::new))
                            .join();
                    return null;
                })
                .when(kafka)
                .flush();
    }

    /** 이벤트마다 따로 커밋하지 않고 한 트랜잭션에 넣는다. */
    private void add(EventType<Probe> type, String topic, String... keys) {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            for (String key : keys) {
                UUID unused = outbox.add(OutboxEvent.of(type, topic, key, new Probe("이름", BigDecimal.ONE)));
            }
        });
    }

    private static String[] keys(String prefix, int count) {
        return IntStream.range(0, count).mapToObj(i -> prefix + i).toArray(String[]::new);
    }

    private List<String> statuses(EventType<Probe> type) {
        return OutboxEvents.ofType(jdbc, type.code()).stream()
                .map(OutboxEvents.Saved::status)
                .toList();
    }

    /** 멈춘 발송기는 다시 시작하기 전까지 보내지 않으므로, 뒤의 시험은 새 컨텍스트에서 돈다. */
    @Test
    @DirtiesContext
    @DisplayName("설계 4.12 대량 이벤트가 쌓여 보내는 중에 막혀도, 따로 보낼 종류는 기다리지 않고 나간다")
    void doesNotWaitForBacklog() {
        CompletableFuture<SendResult<String, String>> stuck = new CompletableFuture<>();
        reply = key -> key.startsWith("bulk") ? stuck : CompletableFuture.completedFuture(null);
        // 한 번에 집는 줄 수(100)보다 많이 밀려 있다
        add(BULK, "probed", keys("bulk", 250));

        relay.start();
        try {
            await().until(() -> sent.size() == 100);
            add(URGENT, "urgent", "urgent");

            await().untilAsserted(() -> assertThat(statuses(URGENT)).containsExactly("SENT"));
            assertThat(statuses(BULK)).hasSize(250).containsOnly("PENDING");

            stuck.complete(null);
            await().untilAsserted(() -> assertThat(statuses(BULK)).containsOnly("SENT"));
        } finally {
            stuck.complete(null);
            relay.stop();
        }
        assertThat(relay.isRunning()).isFalse();
        assertThat(sent).hasSize(251).doesNotHaveDuplicates();
    }

    @Test
    @DirtiesContext
    @DisplayName("설계 4.12 따로 보낼 종류가 보내는 중에 막혀도, 나머지 이벤트는 기다리지 않고 나간다")
    void doesNotHoldTheRest() {
        CompletableFuture<SendResult<String, String>> stuck = new CompletableFuture<>();
        reply = key -> key.startsWith("urgent") ? stuck : CompletableFuture.completedFuture(null);
        add(URGENT, "urgent", "urgent");

        relay.start();
        try {
            await().until(() -> sent.contains("urgent"));
            add(BULK, "probed", keys("bulk", 250));

            await().untilAsserted(() -> assertThat(statuses(BULK)).hasSize(250).containsOnly("SENT"));
            assertThat(statuses(URGENT)).containsExactly("PENDING");

            stuck.complete(null);
            await().untilAsserted(() -> assertThat(statuses(URGENT)).containsExactly("SENT"));
        } finally {
            stuck.complete(null);
            relay.stop();
        }
        assertThat(sent).hasSize(251).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("설계 4.12 이벤트 종류마다 맡는 스레드가 하나다. 따로 보낼 종류가 아니면 기본 스레드가 모두 보낸다")
    void splitsByType() {
        add(URGENT, "urgent", "urgent");
        add(BULK, "probed", "bulk");

        relay.relay();
        assertThat(sent).containsExactly("bulk");

        relay.relaySeparateTypes();
        assertThat(sent).containsExactly("bulk", "urgent");
    }

    @Test
    @DisplayName("설계 4.12 한 pod가 보내는 동안 다른 pod의 두 스레드가 함께 돌아도 같은 줄을 두 번 보내지 않는다")
    void sendsOnceWithTwoPods() {
        add(BULK, "probed", keys("bulk", 5));
        add(URGENT, "urgent", keys("urgent", 5));
        AtomicBoolean isFirst = new AtomicBoolean(true);
        reply = key -> {
            // 줄을 잠근 채 첫 메시지를 보내는 때에 다른 pod가 한 회차를 끝까지 돈다
            if (isFirst.getAndSet(false)) {
                CompletableFuture.allOf(
                                CompletableFuture.runAsync(relay::relay),
                                CompletableFuture.runAsync(relay::relaySeparateTypes))
                        .orTimeout(10, TimeUnit.SECONDS)
                        .join();
            }
            return CompletableFuture.completedFuture(null);
        };

        relay.relaySeparateTypes();

        assertThat(sent).hasSize(10).doesNotHaveDuplicates();
        assertThat(statuses(URGENT)).containsOnly("SENT");
        assertThat(statuses(BULK)).containsOnly("SENT");
    }

    @Test
    @DisplayName("설계 4.12 같은 토픽·같은 키의 앞 이벤트가 기다리면 종류가 달라도 먼저 나가지 않는다")
    void keepsOrderAcrossThreads() {
        add(BULK, "probed", "same");
        add(URGENT, "probed", "same");
        add(BULK, "probed", "same");

        relay.relaySeparateTypes();
        assertThat(sent).isEmpty();

        relay.relay();
        assertThat(statuses(BULK)).containsExactly("SENT", "PENDING");
        relay.relaySeparateTypes();
        relay.relay();
        assertThat(OutboxEvents.all(jdbc)).allMatch(event -> event.status().equals("SENT"));
    }
}
