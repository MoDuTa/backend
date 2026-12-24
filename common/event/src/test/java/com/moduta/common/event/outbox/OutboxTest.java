package com.moduta.common.event.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;
import static org.awaitility.Awaitility.await;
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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.KafkaException;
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
            "moduta.outbox.topics=probed,broken,broken2,broken3,broken4"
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
    DataSource dataSource;

    @Autowired
    MovableClock clock;

    @Autowired
    SimpleMeterRegistry meters;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Value("${spring.datasource.url}")
    String databaseUrl;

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
        return addTo("probed", key);
    }

    private UUID addTo(String topic, String key) {
        return outbox.add(
                OutboxEvent.of(EventTestApplication.PROBED, topic, key, new Probe("이름", new BigDecimal("1.10"))));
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
    @DisplayName("규격 4.3 Kafka에 닿지 못하면 10번이 넘어도 포기하지 않고, 돌아오면 넣은 순서대로 보낸다")
    void waitsOutKafkaOutage() {
        UUID first = inTransaction(() -> add("same"));
        UUID second = inTransaction(() -> add("same"));
        // 토픽 정보가 없으면 보낼 때, 있으면 보낸 뒤에 실패한다. 둘 다 Spring이 원인을 감싼다
        KafkaException unreachable = new KafkaException("보내지 못함", new TimeoutException("브로커가 없음"));
        reply = () -> {
            throw unreachable;
        };
        rounds(6);
        reply = () -> CompletableFuture.failedFuture(unreachable);
        rounds(14);
        assertThat(OutboxEvents.all(jdbc))
                .extracting(OutboxEvents.Saved::status, OutboxEvents.Saved::attemptCount)
                .containsExactly(tuple("PENDING", 20), tuple("PENDING", 0));

        sent.clear();
        reply = () -> CompletableFuture.completedFuture(null);
        relay.relay();
        assertThat(sent).containsExactly("same " + first, "same " + second);
        assertThat(statuses()).containsOnly("SENT");
    }

    private void rounds(int count) {
        for (int round = 0; round < count; round++) {
            relay.relay();
            clock.advance(Duration.ofMinutes(5));
        }
    }

    @Test
    @DisplayName("설계 4.12 재전송 도구는 보내지 못한 이벤트를 모두, 또는 고른 이벤트만 다시 보낼 줄로 바꾼다")
    void resendsWithTool() {
        UUID failed = inTransaction(() -> add("k1"));
        inTransaction(() -> add("k2"));
        UUID alreadySent = inTransaction(() -> add("k3"));
        jdbc.sql("UPDATE outbox_event SET status = 'FAILED', attempt_count = 11, next_attempt_at = NULL")
                .update();
        jdbc.sql("UPDATE outbox_event SET status = 'SENT', sent_at = now() WHERE event_id = ?")
                .param(alreadySent)
                .update();

        OffsetDateTime calledAt = OffsetDateTime.now(ZoneOffset.UTC);
        resend("--event-id=" + failed);
        assertThat(statuses()).containsExactly("PENDING", "FAILED", "SENT");
        assertThatIllegalStateException()
                .isThrownBy(() -> resend("--event-id=" + failed, "--event-id=" + alreadySent))
                .withMessageContaining(failed.toString());
        // 하나라도 다시 보낼 수 없으면 함께 고른 이벤트도 그대로 둔다
        assertThat(statuses()).containsExactly("PENDING", "FAILED", "SENT");

        resend("--event-id=" + alreadySent);
        assertThat(statuses()).containsExactly("PENDING", "FAILED", "PENDING");

        resend("--all-failed");
        // 시험 중에 시계를 맞춰 시각이 뒤로 가도 결과가 같도록, 앞뒤가 아니라 도구를 부른 시각과 가까운지 본다
        assertThat(jdbc.sql("""
                                SELECT next_attempt_at FROM outbox_event
                                WHERE status = 'PENDING' AND attempt_count = 0 AND sent_at IS NULL
                                """).query(OffsetDateTime.class).list())
                .hasSize(3)
                .allSatisfy(
                        nextAttemptAt -> assertThat(nextAttemptAt).isCloseTo(calledAt, within(60, ChronoUnit.SECONDS)));

        assertThatIllegalArgumentException().isThrownBy(() -> resend());
        assertThatIllegalArgumentException().isThrownBy(() -> resend("--all-failed", "--event-id=" + failed));
    }

    @Test
    @DisplayName("설계 4.12 재전송 도구는 돌린 시각을 다음에 보낼 시각으로 적는다")
    void resendsFromNow() throws Exception {
        UUID selected = inTransaction(() -> add("k1"));
        inTransaction(() -> add("k2"));
        jdbc.sql("UPDATE outbox_event SET status = 'FAILED', next_attempt_at = NULL")
                .update();
        // main으로 띄우면 실제 시계를 쓰므로, 시계를 멈춰 두고 도구가 하는 일만 부른다
        ApplicationRunner tool = new OutboxResendApplication().reopenEvents(jdbc, dataSource, clock);

        clock.advance(Duration.ofMinutes(1));
        Instant selectedAt = clock.instant();
        tool.run(new DefaultApplicationArguments("--event-id=" + selected));
        clock.advance(Duration.ofMinutes(1));
        Instant allFailedAt = clock.instant();
        tool.run(new DefaultApplicationArguments("--all-failed"));

        assertThat(jdbc.sql("SELECT next_attempt_at FROM outbox_event ORDER BY event_id")
                        .query(OffsetDateTime.class)
                        .list())
                .extracting(OffsetDateTime::toInstant)
                .containsExactly(selectedAt, allFailedAt);
    }

    @Test
    @DisplayName("설계 4.12 재전송 도구는 인자를 잘못 적으면 아무것도 바꾸지 않는다")
    void refusesWrongResendOptions() {
        UUID failed = inTransaction(() -> add("k1"));
        jdbc.sql("UPDATE outbox_event SET status = 'FAILED', next_attempt_at = NULL")
                .update();
        String selected = "--event-id=" + failed;

        for (List<String> options : List.of(
                List.of("--all-failed=false"),
                List.of("--all-failed=true"),
                List.of("--all-failed="),
                List.of("--all-failed", "false"),
                List.of("--all-failed", "--event-id"),
                List.of("--all-failed", selected),
                List.of("--event-id"),
                List.of("--event-id="),
                List.of(selected, "--event-id=번호 아님"),
                List.of(selected, "남는 인자"),
                List.of(selected, "--event-id"),
                List.of("--event-id", selected),
                List.of(selected, "--dry-run"),
                List.of("--all-failed", "--dry-run"),
                List.of("--all-failed", "--event-ids=" + failed))) {
            assertThatIllegalArgumentException()
                    .as(options.toString())
                    .isThrownBy(() -> resend(options.toArray(String[]::new)));
        }
        assertThat(statuses()).containsExactly("FAILED");
    }

    private List<String> statuses() {
        return OutboxEvents.all(jdbc).stream().map(OutboxEvents.Saved::status).toList();
    }

    private void resend(String... options) {
        List<String> arguments = new ArrayList<>(List.of(options));
        arguments.addAll(List.of(
                "--moduta.service-name=station",
                "--moduta.scope=REGION",
                "--moduta.tenant-id=001",
                "--spring.datasource.url=" + databaseUrl,
                "--spring.datasource.password=local"));
        OutboxResendApplication.main(arguments.toArray(String[]::new));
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
    @DisplayName("설계 4.12 한 토픽이 고장 나면 그 토픽의 뒤 이벤트만 기다리고, 키가 같아도 다른 토픽의 이벤트는 나간다")
    void doesNotHoldBackSameKeyOfOtherTopic() {
        inTransaction(() -> addTo("broken", "same"));
        inTransaction(() -> addTo("broken", "same"));
        UUID healthy = inTransaction(() -> add("same"));
        doThrow(new TimeoutException("토픽이 없음")).when(kafka).send(eq("001.station.broken"), anyString(), anyString());

        relay.relay();

        assertThat(sent).containsExactly("same " + healthy);
        assertThat(OutboxEvents.all(jdbc))
                .extracting(OutboxEvents.Saved::attemptCount)
                .containsExactly(1, 0, 1);
    }

    @Test
    @DisplayName("설계 4.12 정상 이벤트가 끊이지 않아도 실패한 토픽을 다음 회차에 다시 해 보고, 막힌 토픽이 많아도 정상 이벤트는 나간다")
    void retriesFailedTopicsUnderLoad() {
        List<String> brokenTopics = List.of("broken", "broken2", "broken3", "broken4");
        brokenTopics.forEach(topic -> inTransaction(() -> addTo(topic, topic)));
        inTransaction(() -> add("0"));
        int enough = 1000;
        AtomicInteger healthy = new AtomicInteger();
        AtomicInteger broken = new AtomicInteger();
        when(kafka.send(anyString(), anyString(), anyString())).thenAnswer(call -> {
            if (call.<String>getArgument(0).contains("broken")) {
                broken.incrementAndGet();
                clock.advance(Duration.ofSeconds(3));
                throw new TimeoutException("토픽이 없음");
            }
            clock.advance(Duration.ofMillis(50));
            // 보낼 때마다 새 이벤트가 하나 들어온다. 회차가 끝나지 않으면 enough에서 멈춘다
            if (healthy.incrementAndGet() < enough) {
                add("n" + healthy.get());
            }
            return CompletableFuture.completedFuture(null);
        });

        relay.relay();
        assertThat(broken).hasValue(brokenTopics.size());
        assertThat(healthy).hasValueBetween(1, enough - 1);

        relay.relay();
        assertThat(broken).hasValue(brokenTopics.size() * 2);
    }

    @Test
    @DisplayName("규격 10장 지우는 사이에 다시 보내기로 바뀐 줄은 지우지 않는다")
    void keepsEventReopenedDuringCleanup() {
        UUID eventId = inTransaction(() -> add("k1"));
        relay.relay();
        clock.advance(Duration.ofDays(7).plusSeconds(1));

        CompletableFuture<Integer> deleted = inTransaction(() -> {
            outbox.resend(eventId);
            CompletableFuture<Integer> cleanup =
                    CompletableFuture.supplyAsync(() -> expiredRows.delete().applyAsInt(10));
            // 정리가 이 줄을 골라 잠금을 기다릴 때까지 커밋하지 않는다
            await().pollInSameThread().until(() -> isBlockingOthers());
            return cleanup;
        });

        assertThat(deleted.join()).isZero();
        assertThat(only().status()).isEqualTo("PENDING");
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

    /** 지금 트랜잭션이 잡은 줄을 다른 접속이 기다리는지 */
    private boolean isBlockingOthers() {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM pg_locks
                                       WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))
                        """).query(Boolean.class).single();
    }
}
