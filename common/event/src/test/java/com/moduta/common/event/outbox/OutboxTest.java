package com.moduta.common.event.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.core.testing.TestNumbers;
import com.moduta.common.event.probe.EventTestApplication;
import com.moduta.common.event.probe.EventTestApplication.Probe;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.cleanup.ExpiredRows;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 아웃박스의 줄이 어떻게 바뀌는지 본다. Kafka는 흉내 낸다. */
@IntegrationTest
@SpringBootTest(
        classes = {EventTestApplication.class, OutboxTest.Meters.class},
        properties = {
            "moduta.service-name=station",
            "moduta.scope=REGION",
            "moduta.tenant-id=001",
            "moduta.outbox.enabled=true",
            "moduta.outbox.topics=probed,broken"
        })
class OutboxTest {

    @TestConfiguration
    static class Meters {
        @Bean
        SimpleMeterRegistry meters() {
            return new SimpleMeterRegistry();
        }

        @Bean
        MovableClock clock() {
            return MovableClock.at("2026-12-22T09:00:00");
        }
    }

    @Autowired
    Outbox outbox;

    @Autowired
    OutboxRelay relay;

    @Autowired
    ExpiredRows expiredRows;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    MovableClock clock;

    @Autowired
    SimpleMeterRegistry meters;

    @Autowired
    PlatformTransactionManager transactionManager;

    @MockitoBean
    KafkaTemplate<String, String> kafka;

    /** 보낸 메시지의 {@code 키 이벤트번호} */
    private final List<String> sent = new CopyOnWriteArrayList<>();

    private volatile Supplier<CompletableFuture<SendResult<String, String>>> reply;

    @BeforeEach
    void acceptEverything() {
        reply = () -> CompletableFuture.completedFuture(null);
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            sent.add(call.getArgument(1) + " "
                    + call.<String>getArgument(2).replaceAll(".*\"eventId\":\"([^\"]+)\".*", "$1"));
            return reply.get();
        });
    }

    private <T> T inTransaction(Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    private UUID add(String key) {
        return outbox.add(
                OutboxEvent.of(EventTestApplication.PROBED, "probed", key, new Probe("이름", new BigDecimal("1.10"))));
    }

    private OutboxEvents.Saved only() {
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        return OutboxEvents.all(jdbc).getFirst();
    }

    @Test
    @DisplayName("규격 10장 봉투의 값을 한 줄로 넣고, 지역 서비스는 자기 지자체 번호를 붙인다")
    void savesEnvelope() {
        UUID eventId = inTransaction(() -> add("k1"));

        OutboxEvents.Saved saved = only();
        assertThat(saved.eventId()).isEqualTo(eventId.toString());
        assertThat(saved.topic()).isEqualTo("001.station.probed");
        assertThat(saved.tenantId()).isEqualTo("001");
        assertThat(saved.payload().get("name").asString()).isEqualTo("이름");
        assertThat(saved.status()).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("규격 4.3 업무가 되돌려지면 이벤트도 사라지고, 트랜잭션 밖에서는 넣지 못한다")
    void joinsBusinessTransaction() {
        assertThatIllegalStateException()
                .isThrownBy(() -> inTransaction(() -> {
                    add("k1");
                    throw new IllegalStateException("업무 실패");
                }));
        assertThatIllegalStateException().isThrownBy(() -> add("k1"));

        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("설계 4.12 설정에 없는 토픽과 다른 지자체의 이벤트는 넣지 못한다")
    void refusesUndeclaredTopic() {
        Probe probe = new Probe("a", BigDecimal.ONE);
        assertThatIllegalArgumentException()
                .isThrownBy(() -> inTransaction(
                        () -> outbox.add(OutboxEvent.of(EventTestApplication.PROBED, "typo", "k1", probe))));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> inTransaction(
                        () -> outbox.add(OutboxEvent.of(EventTestApplication.PROBED, "probed", "k1", probe)
                                .withTenant(TestNumbers.DAEJEON))));
    }

    @Test
    @DisplayName("설계 4.12 한 트랜잭션에서 넣은 같은 키의 이벤트는 두 pod가 함께 보내도 넣은 순서대로 한 번씩 나간다")
    void keepsOrderWithTwoPods() {
        List<UUID> added =
                inTransaction(() -> List.of(add("same"), add("same"), add("same"), add("same"), add("other")));

        assertThat(ConcurrentCalls.twice(() -> {
                    relay.relay();
                    return true;
                }))
                .allSatisfy(outcome -> assertThat(outcome.error()).isNull());
        // 다른 pod가 잡고 있어 건너뛴 줄은 다음 회차에 나간다
        relay.relay();

        assertThat(sent.stream().filter(line -> line.startsWith("same")))
                .containsExactlyElementsOf(
                        added.subList(0, 4).stream().map(id -> "same " + id).toList());
        assertThat(sent).hasSize(5);
        assertThat(OutboxEvents.all(jdbc)).allMatch(event -> event.status().equals("SENT"));
    }

    @Test
    @DisplayName("설계 4.12 앞 이벤트가 실패하면 같은 키의 뒤 이벤트는 기다리고 다른 키는 나간다")
    void holdsBackLaterEventsOfSameKey() {
        UUID first = inTransaction(() -> add("same"));
        UUID second = inTransaction(() -> add("same"));
        reply = () -> CompletableFuture.failedFuture(new IllegalStateException("브로커 오류"));
        relay.relay();
        reply = () -> CompletableFuture.completedFuture(null);
        UUID other = inTransaction(() -> add("other"));

        relay.relay();
        assertThat(sent).containsExactly("same " + first, "other " + other);

        clock.advance(Duration.ofSeconds(1));
        relay.relay();
        assertThat(sent).endsWith("same " + first, "same " + second);
    }

    @Test
    @DisplayName("규격 4.3 10번 다시 해도 안 되면 FAILED로 두고, 손으로 다시 보내면 같은 번호로 나간다")
    void givesUpAfterTenRetries() {
        UUID eventId = inTransaction(() -> add("k1"));
        reply = () -> CompletableFuture.failedFuture(new IllegalStateException("브로커 오류"));
        for (int attempt = 1; attempt <= 11; attempt++) {
            assertThat(only().status()).isEqualTo("PENDING");
            relay.relay();
            clock.advance(Duration.ofMinutes(5));
        }

        assertThat(only().status()).isEqualTo("FAILED");
        assertThat(only().attemptCount()).isEqualTo(11);
        assertThat(meters.get("moduta.outbox.failed").counter().count()).isEqualTo(1);

        reply = () -> CompletableFuture.completedFuture(null);
        assertThat(inTransaction(() -> outbox.resend(eventId))).isTrue();
        assertThat(meters.get("moduta.outbox.pending").gauge().value()).isEqualTo(1);
        relay.relay();
        assertThat(only().status()).isEqualTo("SENT");
        assertThat(sent).hasSize(12).containsOnly("k1 " + eventId);
    }

    @Test
    @DisplayName("설계 4.12 브로커에 닿지 못하면 한 줄만 써 보고 다음 회차로 넘긴다")
    void stopsBatchWhenBrokerIsDown() {
        inTransaction(() -> List.of(add("k1"), add("k2"), add("k3")));
        reply = () -> {
            throw new TimeoutException("메타데이터를 받지 못함");
        };

        relay.relay();

        assertThat(sent).hasSize(1);
        assertThat(OutboxEvents.all(jdbc))
                .extracting(OutboxEvents.Saved::attemptCount)
                .containsExactly(1, 0, 0);
    }

    @Test
    @DisplayName("설계 4.12 한 토픽이 고장 나도 다른 토픽의 이벤트는 같은 회차에 나간다")
    void sendsOtherTopicsWhenOneFails() {
        inTransaction(() -> {
            // 한 번에 집는 줄 수(100)보다 많이 밀려 있다
            for (int i = 0; i < 150; i++) {
                outbox.add(OutboxEvent.of(
                        EventTestApplication.PROBED, "broken", "b" + i, new Probe("이름", BigDecimal.ONE)));
            }
            return null;
        });
        UUID healthy = inTransaction(() -> add("ok"));
        doThrow(new TimeoutException("토픽이 없음")).when(kafka).send(eq("001.station.broken"), anyString(), anyString());

        relay.relay();

        assertThat(sent).containsExactly("ok " + healthy);
        assertThat(OutboxEvents.all(jdbc).stream().filter(event -> event.attemptCount() > 0))
                .hasSize(2);
        assertThat(meters.get("moduta.outbox.pending").gauge().value()).isEqualTo(150);
    }

    @Test
    @DisplayName("규격 10장 보낸 지 7일이 지난 줄만 지운다. 보내지 못한 줄은 오래돼도 남긴다")
    void deletesOldSentEvents() {
        inTransaction(() -> add("k1"));
        relay.relay();
        reply = () -> CompletableFuture.failedFuture(new IllegalStateException("브로커 오류"));
        UUID unsent = inTransaction(() -> add("k2"));
        relay.relay();

        assertThat(expiredRows.delete().applyAsInt(10)).isZero();
        clock.advance(Duration.ofDays(7).plusSeconds(1));
        assertThat(expiredRows.delete().applyAsInt(10)).isEqualTo(1);
        assertThat(only().eventId()).isEqualTo(unsent.toString());
    }
}
