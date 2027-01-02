package com.moduta.common.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.event.probe.EventTestApplication;
import com.moduta.common.event.probe.EventTestApplication.Probe;
import com.moduta.common.event.probe.EventTestApplication.ProbeHandler;
import com.moduta.common.event.replay.DeadLetterReplayApplication;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.WithKafka;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 아웃박스에서 실제 Kafka를 거쳐 처리기까지 간다. 재시도 간격만 줄였다. */
@IntegrationTest
@WithKafka
@SpringBootTest(
        classes = EventTestApplication.class,
        properties = {
            "moduta.service-name=billing",
            "moduta.scope=CENTRAL",
            "moduta.outbox.enabled=true",
            "moduta.outbox.topics=probed",
            "moduta.outbox.poll-interval=50ms",
            "moduta.processed-event.enabled=true",
            "moduta.kafka.retry-delays=100ms,200ms,300ms,400ms"
        })
class EventKafkaTest {

    private static final String TOPIC = "central.billing.probed";
    private static final String DEAD_LETTERS = TOPIC + ".billing-central.dlt";

    @Autowired
    Outbox outbox;

    @Autowired
    ProbeHandler handler;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Value("${spring.kafka.bootstrap-servers}")
    String bootstrapServers;

    @BeforeEach
    void reset() {
        handler.received.clear();
        handler.work = probe -> {};
    }

    private void publish(String name) {
        publish(name, name);
    }

    private void publish(String key, String name) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> outbox.add(OutboxEvent.of(
                                EventTestApplication.PROBED, "probed", key, new Probe(name, new BigDecimal("1.10")))
                        .withTenant(new TenantId("001"))));
    }

    private int processed(String name) {
        return jdbc.sql("SELECT count(*) FROM probe WHERE name = ?")
                .param(name)
                .query(Integer.class)
                .single();
    }

    private <T> T admin(AdminCall<T> call) {
        try (AdminClient admin = AdminClient.create(Map.of("bootstrap.servers", bootstrapServers))) {
            return call.run(admin);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    interface AdminCall<T> {
        T run(AdminClient admin) throws Exception;
    }

    private long deadLetters() {
        return admin(client -> {
            long total = 0;
            for (int partition = 0; partition < 3; partition++) {
                TopicPartition target = new TopicPartition(DEAD_LETTERS, partition);
                total += client.listOffsets(Map.of(target, OffsetSpec.latest()))
                        .partitionResult(target)
                        .get()
                        .offset();
            }
            return total;
        });
    }

    @Test
    @DisplayName("규격 4.3 커밋된 이벤트가 Kafka를 거쳐 처리되고 아웃박스는 SENT가 된다")
    void deliversCommittedEvent() {
        publish("배달");

        await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(processed("배달")).isEqualTo(1);
            assertThat(OutboxEvents.all(jdbc)).allMatch(event -> event.status().equals("SENT"));
        });
        assertThat(handler.received.getFirst().amount()).isEqualByComparingTo("1.10");
    }

    @Test
    @DisplayName("설계 7.9 추적을 켜지 않으면 이벤트에 추적 헤더를 붙이지 않는다")
    void addsNoTraceHeaderByDefault() {
        publish("헤더");

        ConsumerRecord<String, String> sent = find("헤더");

        assertThat(sent.headers().lastHeader("traceparent")).isNull();
    }

    private ConsumerRecord<String, String> find(String key) {
        Map<String, Object> settings = Map.of("bootstrap.servers", bootstrapServers);
        try (KafkaConsumer<String, String> consumer =
                new KafkaConsumer<>(settings, new StringDeserializer(), new StringDeserializer())) {
            List<TopicPartition> partitions = IntStream.range(0, 3)
                    .mapToObj(partition -> new TopicPartition(TOPIC, partition))
                    .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(Duration.ofSeconds(20)).until(() -> {
                consumer.poll(Duration.ofMillis(200)).records(TOPIC).forEach(record -> {
                    if (key.equals(record.key())) found.add(record);
                });
                return !found.isEmpty();
            });
            return found.getFirst();
        }
    }

    @Test
    @DisplayName("설계 4.12 보내는 토픽, 재시도 토픽 네 개, 실패 토픽만 같은 파티션 수로 만든다")
    void createsTopics() {
        List<String> names = admin(client -> client.listTopics().names().get().stream()
                .filter(name -> name.startsWith("central."))
                .sorted()
                .toList());
        assertThat(names)
                .containsExactly(
                        TOPIC,
                        DEAD_LETTERS,
                        TOPIC + ".billing-central.retry-100",
                        TOPIC + ".billing-central.retry-200",
                        TOPIC + ".billing-central.retry-300",
                        TOPIC + ".billing-central.retry-400");
        Map<String, TopicDescription> topics =
                admin(client -> client.describeTopics(names).allTopicNames().get());
        assertThat(topics.values()).allMatch(topic -> topic.partitions().size() == 3);
    }

    @Test
    @DisplayName("규격 4.3 실패하면 재시도 토픽에서 다시 처리하고, 그동안 뒤의 이벤트는 막히지 않는다")
    void retriesWithoutBlocking() {
        AtomicBoolean isFixed = new AtomicBoolean();
        handler.work = probe -> {
            if (probe.name().equals("앞") && !isFixed.get()) {
                throw new IllegalStateException("잠깐 안 됨");
            }
        };
        // 같은 키라 같은 파티션에서 차례로 받는다
        publish("같은 키", "앞");
        publish("같은 키", "뒤");

        await().atMost(Duration.ofSeconds(20)).until(() -> processed("뒤") == 1);
        assertThat(processed("앞")).isZero();

        isFixed.set(true);
        await().atMost(Duration.ofSeconds(20)).until(() -> processed("앞") == 1);
    }

    @Test
    @DisplayName("규격 4.3 10번 다시 해도 안 되면 실패 토픽으로 가고, 원인을 고친 뒤 다시 보내면 처리된다")
    void movesToDeadLettersAndReplays() {
        long before = deadLetters();
        AtomicInteger attempts = new AtomicInteger();
        handler.work = probe -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("계속 안 됨");
        };
        publish("고장");
        await().atMost(Duration.ofSeconds(40)).until(() -> deadLetters() == before + 1);
        assertThat(attempts).hasValue(11);

        handler.work = probe -> {};
        replay();
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(processed("고장")).isEqualTo(1));

        // 이미 다시 보낸 것은 또 보내지 않는다
        int received = handler.received.size();
        replay();
        publish("그 뒤");
        await().atMost(Duration.ofSeconds(20)).until(() -> processed("그 뒤") == 1);
        assertThat(handler.received).hasSize(received + 1);
    }

    @Test
    @DisplayName("설계 4.12 읽지 못하는 메시지는 재시도 없이 바로 실패 토픽으로 간다")
    void sendsUnreadableMessageStraightToDeadLetters() {
        long before = deadLetters();

        kafka.send(TOPIC, "k", "{ 깨진 봉투");
        kafka.send(TOPIC, "k", """
                {"eventId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001","eventType":"EV-PRB-01","schemaVersion":2,
                 "occurredAt":"2026-12-16T14:00:00+09:00","tenantId":"001","payload":{}}""");

        await().atMost(Duration.ofSeconds(20)).until(() -> deadLetters() == before + 2);
        assertThat(handler.received).isEmpty();
    }

    @Test
    @DisplayName("규격 4.2 판이 소수인 봉투는 버림해 읽지 않고 재시도 없이 바로 실패 토픽으로 보낸다")
    void sendsFractionalVersionStraightToDeadLetters() {
        long before = deadLetters();

        kafka.send(TOPIC, "k", """
                {"eventId":"0193d4e7-1da0-7fa4-a501-f4c7b1632004","eventType":"EV-PRB-01","schemaVersion":1.9,
                 "occurredAt":"2026-12-16T14:00:00+09:00","tenantId":"001","payload":{"name":"소수 판","amount":1}}""");

        await().atMost(Duration.ofSeconds(20)).until(() -> deadLetters() == before + 1);
        assertThat(handler.received).isEmpty();
    }

    @Test
    @DisplayName("규격 4.3 Kafka에서 같은 이벤트를 두 번 받아도 한 번만 처리한다")
    void processesDuplicateDeliveryOnce() {
        String duplicate = """
                {"eventId":"0193d4e7-1da0-7fa4-a501-f4c7b1632002","eventType":"EV-PRB-01","schemaVersion":1,
                 "occurredAt":"2026-12-16T14:00:00+09:00","tenantId":"001","payload":{"name":"중복","amount":1}}""";
        kafka.send(TOPIC, "k", duplicate);
        kafka.send(TOPIC, "k", duplicate);
        // 같은 키라 같은 파티션에서 앞의 두 건을 다 받은 뒤에 온다
        kafka.send(TOPIC, "k", duplicate.replace("1632002", "1632003").replace("중복", "마지막"));

        await().atMost(Duration.ofSeconds(20)).until(() -> processed("마지막") == 1);
        assertThat(processed("중복")).isEqualTo(1);
        assertThat(handler.received).hasSize(2);
    }

    @Test
    @DisplayName("규격 4.3 Kafka가 받아 주지 않으면 아웃박스에 남겨 두고, 받을 수 있게 되면 보낸다")
    void keepsEventUntilKafkaAccepts() {
        String missing = "test.late";
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            outbox.add(
                    OutboxEvent.of(EventTestApplication.PROBED, "probed", "늦은 토픽", new Probe("늦은 토픽", BigDecimal.ONE))
                            .withTenant(new TenantId("001")));
            jdbc.sql("UPDATE outbox_event SET topic = ?").param(missing).update();
        });

        await().atMost(Duration.ofSeconds(20))
                .until(() -> jdbc.sql("SELECT attempt_count FROM outbox_event")
                                .query(Integer.class)
                                .single()
                        >= 1);
        assertThat(OutboxEvents.all(jdbc)).allMatch(event -> event.status().equals("PENDING"));

        admin(client -> client.createTopics(List.of(new NewTopic(missing, 1, (short) 1)))
                .all()
                .get());
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> assertThat(OutboxEvents.all(jdbc))
                        .allMatch(event -> event.status().equals("SENT")));
        long arrived = admin(client -> {
            TopicPartition target = new TopicPartition(missing, 0);
            return client.listOffsets(Map.of(target, OffsetSpec.latest()))
                    .partitionResult(target)
                    .get()
                    .offset();
        });
        assertThat(arrived).isEqualTo(1);
    }

    private void replay() {
        DeadLetterReplayApplication.main(new String[] {
            "--moduta.service-name=billing",
            "--moduta.scope=CENTRAL",
            "--spring.kafka.bootstrap-servers=" + bootstrapServers,
            // 서비스가 이렇게 정해도 쌓인 것을 건너뛰지 않는다
            "--spring.kafka.consumer.auto-offset-reset=latest",
            "--topic=" + TOPIC
        });
    }
}
