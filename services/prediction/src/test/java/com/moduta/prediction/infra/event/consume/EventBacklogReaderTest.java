package com.moduta.prediction.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.topic.RegionTopics;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.WithKafka;
import com.moduta.prediction.application.collect.RecordStockChange;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.ListOffsetsResult.ListOffsetsResultInfo;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.LeaderNotAvailableException;
import org.apache.kafka.common.internals.KafkaFutureImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * D-PRD-27·43 재고·이용 이벤트가 밀렸는지를 실제 Kafka의 커밋 위치로 본다. 파티션은 배포와 같은 3개다.
 *
 * <p>컨슈머를 멈춰 밀린 상태를 만든다. 재시도 토픽까지 진짜로 거치므로 재시도 간격만 줄였다.
 */
@IntegrationTest
@WithKafka
@SpringBootTest(properties = "moduta.kafka.retry-delays=3s,100ms,200ms,300ms")
class EventBacklogReaderTest {

    private static final String STOCK = "001.rental.station-stock-changed";
    private static final String RENT = "001.rental.rent-confirmed";
    private static final String RIDE = "001.rental.ride-ended";
    private static final EventBacklog DONE = new EventBacklog(State.DONE, State.DONE);

    @TestConfiguration(proxyBeanMethods = false)
    static class RentalTopics {

        /** 원래는 rental이 만드는 토픽 */
        @Bean
        KafkaAdmin.NewTopics rentalTopics() {
            return new KafkaAdmin.NewTopics(
                    new NewTopic(STOCK, 3, (short) 1), new NewTopic(RENT, 3, (short) 1), new NewTopic(RIDE, 3, (short)
                            1));
        }
    }

    @Autowired
    EventBacklogReader reader;

    @Autowired
    KafkaListenerEndpointRegistry listeners;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @Autowired
    KafkaAdmin admin;

    @Autowired
    DeploymentNames names;

    @Autowired
    RegionTopics regionTopics;

    @MockitoBean
    RecordStockChange recordStockChange;

    /** 시험마다 새 시각을 써서 앞 시험이 보낸 이벤트와 섞이지 않게 한다. */
    private final OffsetDateTime snapshotAt = OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(1);

    @BeforeEach
    void catchUp() {
        doNothing().when(recordStockChange).execute(any());
        container(STOCK).start();
        container(RENT).start();
        awaitState(DONE);
    }

    private EventBacklog check() {
        return reader.check(snapshotAt, snapshotAt.minusSeconds(30));
    }

    private void awaitState(EventBacklog expected) {
        await().atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofMillis(100))
                .untilAsserted(() -> assertThat(check()).isEqualTo(expected));
    }

    private MessageListenerContainer container(String topic) {
        return listeners.getAllListenerContainers().stream()
                .filter(container ->
                        List.of(container.getContainerProperties().getTopics()).contains(topic))
                .findFirst()
                .orElseThrow();
    }

    /** 멈춘 뒤에 돌아와야 다음 이벤트가 처리되지 않는다. */
    private void stop(String topic) throws InterruptedException {
        var stopped = new CountDownLatch(1);
        container(topic).stop(stopped::countDown);
        assertThat(stopped.await(20, TimeUnit.SECONDS)).isTrue();
    }

    private void send(String topic, String eventType, int partition, OffsetDateTime sentAt) throws Exception {
        String body = """
                {"eventId":"%s","eventType":"%s","schemaVersion":1,"occurredAt":"2026-12-19T15:42:10+09:00",
                 "tenantId":"001","payload":{"stationId":"001-S1","availableCount":7,"stockSeq":318,
                 "changedAt":"2026-12-19T15:42:10+09:00","isResend":false}}
                """.formatted(UUID.randomUUID(), eventType);
        kafka.send(new ProducerRecord<>(topic, partition, sentAt.toInstant().toEpochMilli(), "001-S1", body))
                .get();
    }

    private void sendStock(int partition, OffsetDateTime sentAt) throws Exception {
        send(STOCK, "EV-RNT-05", partition, sentAt);
    }

    @Test
    @DisplayName("D-PRD-43 한 번도 커밋하지 않은 파티션이 비어 있으면 밀리지 않은 것이고, 하나라도 처리하지 못했으면 밀린 것이다")
    void findsStockBacklog() throws Exception {
        stop(STOCK);
        assertThat(check()).isEqualTo(DONE);
        sendStock(0, snapshotAt.minusMinutes(5));
        sendStock(2, snapshotAt.minusMinutes(1));
        assertThat(check()).isEqualTo(new EventBacklog(State.LAGGED, State.DONE));

        container(STOCK).start();
        awaitState(DONE);
    }

    @Test
    @DisplayName("D-PRD-43 마지막 30초에 보낸 것만 남으면 봐줄 수 있고, 입력을 모으는 시각부터 보낸 것은 남아도 된다")
    void allowsRecentEvents() throws Exception {
        stop(STOCK);
        sendStock(1, snapshotAt);
        assertThat(check()).isEqualTo(DONE);
        sendStock(0, snapshotAt.minusSeconds(30));
        assertThat(check()).isEqualTo(new EventBacklog(State.RECENT_LEFT, State.DONE));
        sendStock(2, snapshotAt.minusSeconds(31));
        assertThat(check()).isEqualTo(new EventBacklog(State.LAGGED, State.DONE));
    }

    @Test
    @DisplayName("D-PRD-27 이용 이벤트는 대여와 반납 토픽을 함께 보고, 재고와 따로 가린다")
    void separatesUsage() throws Exception {
        stop(RENT);
        send(RENT, "EV-RNT-01", 1, snapshotAt.minusMinutes(3));
        assertThat(check()).isEqualTo(new EventBacklog(State.DONE, State.LAGGED));
    }

    @Test
    @DisplayName("D-PRD-43 재시도 토픽에 남아 있으면 밀린 것이고, 다시 처리해 성공하면 밀리지 않은 것이다")
    void findsRetryBacklog() throws Exception {
        AtomicBoolean isFailing = new AtomicBoolean(true);
        AtomicBoolean isCalled = new AtomicBoolean();
        doAnswer(call -> {
                    isCalled.set(true);
                    if (isFailing.getAndSet(false)) {
                        throw new IllegalStateException("잠깐 실패");
                    }
                    return null;
                })
                .when(recordStockChange)
                .execute(any());
        sendStock(0, snapshotAt.minusMinutes(2));
        await().atMost(Duration.ofSeconds(20)).untilTrue(isCalled);
        // 원래 토픽은 곧 커밋되고 이벤트는 재시도 토픽에서 3초를 기다린다. 기다리는 동안 내내 밀린 것이다
        await().during(Duration.ofSeconds(2))
                .atMost(Duration.ofSeconds(3))
                .until(() -> check().equals(new EventBacklog(State.LAGGED, State.DONE)));
        awaitState(DONE);
        assertThat(isFailing).isFalse();
    }

    @Test
    @DisplayName("D-PRD-43 끝내 실패해 실패 토픽으로 간 이벤트는 기다리지 않는다")
    void ignoresDeadLetters() throws Exception {
        doThrow(new IllegalStateException("계속 실패")).when(recordStockChange).execute(any());
        sendStock(0, snapshotAt.minusMinutes(2));
        await().atMost(Duration.ofSeconds(20))
                .untilAsserted(() -> verify(recordStockChange, atLeast(5)).execute(any()));
        awaitState(DONE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost:1", "no-such-host.invalid:9092"})
    @DisplayName("F-PRD-05 E13 Kafka에 닿지 못하거나 주소를 풀지 못하면 확인하지 못한 것이라 밀린 것으로 본다")
    void treatsUnreachableAsLagged(String address) {
        KafkaAdmin unreachable = new KafkaAdmin(Map.of("bootstrap.servers", address));
        long startedAt = System.nanoTime();
        assertThat(new EventBacklogReader(unreachable, regionTopics, names)
                        .check(snapshotAt, snapshotAt.minusSeconds(30)))
                .isEqualTo(new EventBacklog(State.LAGGED, State.LAGGED));
        assertThat(Duration.ofNanos(System.nanoTime() - startedAt)).isLessThan(Duration.ofSeconds(8));
    }

    @ParameterizedTest
    @CsvSource({"rent-confirmed, DONE, LAGGED", "ride-ended, DONE, LAGGED", "station-stock-changed, LAGGED, DONE"})
    @DisplayName("D-PRD-27·43 한쪽 토픽의 위치만 확인하지 못하면 그쪽만 밀린 것으로 본다")
    void separatesUnreadableTopic(String event, State stock, State usage) {
        AdminClient client = spy(AdminClient.create(admin.getConfigurationProperties()));
        doAnswer(call -> {
                    Map<TopicPartition, OffsetSpec> request = call.getArgument(0);
                    boolean isBroken = request.keySet().stream()
                            .anyMatch(partition -> partition.topic().equals("001.rental." + event));
                    if (!isBroken) {
                        return call.callRealMethod();
                    }
                    var noLeader = new KafkaFutureImpl<ListOffsetsResultInfo>();
                    noLeader.completeExceptionally(new LeaderNotAvailableException("리더가 없는 파티션"));
                    return new ListOffsetsResult(Map.of(new TopicPartition("001.rental." + event, 0), noLeader));
                })
                .when(client)
                .listOffsets(any());
        try (var clients = mockStatic(AdminClient.class)) {
            clients.when(() -> AdminClient.create(anyMap())).thenReturn(client);
            assertThat(check()).isEqualTo(new EventBacklog(stock, usage));
        }
    }

    @Test
    @DisplayName("F-PRD-05 E13 원래 토픽이 없으면 밀린 것으로 본다")
    void treatsMissingTopicAsLagged() throws Exception {
        try (var client = AdminClient.create(admin.getConfigurationProperties())) {
            stop(RIDE);
            client.deleteTopics(List.of(RIDE)).all().get();
            await().atMost(Duration.ofSeconds(20))
                    .untilAsserted(() -> assertThat(check()).isEqualTo(new EventBacklog(State.DONE, State.LAGGED)));
            client.createTopics(List.of(new NewTopic(RIDE, 3, (short) 1))).all().get();
        }
        container(RIDE).start();
        awaitState(DONE);
    }
}
