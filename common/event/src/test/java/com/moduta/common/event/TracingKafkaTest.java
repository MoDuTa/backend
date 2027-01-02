package com.moduta.common.event;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.event.probe.EventTestApplication;
import com.moduta.common.event.probe.EventTestApplication.Probe;
import com.moduta.common.event.probe.EventTestApplication.ProbeHandler;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.testsupport.WithKafka;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import zipkin2.reporter.BytesMessageSender;
import zipkin2.reporter.Encoding;

/** 추적을 켠 서비스에서 아웃박스, 실제 Kafka, 재시도 토픽을 거치는 동안 Zipkin으로 보낸 기록을 본다. */
@IntegrationTest
@WithKafka
@SpringBootTest(
        classes = {EventTestApplication.class, TracingKafkaTest.Zipkin.class},
        properties = {
            "moduta.service-name=billing",
            "moduta.scope=CENTRAL",
            "moduta.outbox.enabled=true",
            "moduta.outbox.topics=probed",
            "moduta.outbox.poll-interval=50ms",
            "moduta.processed-event.enabled=true",
            "moduta.kafka.retry-delays=100ms,200ms,300ms,400ms",
            "management.tracing.export.enabled=true",
            "management.tracing.sampling.probability=1.0"
        })
class TracingKafkaTest {

    private static final String TOPIC = "central.billing.probed";
    private static final String RETRY = TOPIC + ".billing-central.retry-100";
    private static final String DEAD_LETTER = TOPIC + ".billing-central.dlt";

    /** Zipkin 대신 받아 둔다. 보내는 글자 그대로다. */
    @TestConfiguration(proxyBeanMethods = false)
    static class Zipkin {

        static final List<JsonNode> SPANS = new CopyOnWriteArrayList<>();

        @Bean
        BytesMessageSender zipkinSender() {
            return new BytesMessageSender.Base(Encoding.JSON) {
                @Override
                public int messageMaxBytes() {
                    return 500_000;
                }

                @Override
                public void send(List<byte[]> encodedSpans) {
                    encodedSpans.forEach(span -> SPANS.add(JsonMapper.shared().readTree(span)));
                }

                @Override
                public void close() {}
            };
        }
    }

    @Autowired
    Outbox outbox;

    @Autowired
    ProbeHandler handler;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    KafkaTemplate<String, String> kafka;

    @BeforeEach
    void reset() {
        handler.received.clear();
        handler.work = probe -> {};
        Zipkin.SPANS.clear();
    }

    private void publish(String name) {
        new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> outbox.add(
                        OutboxEvent.of(EventTestApplication.PROBED, "probed", name, new Probe(name, BigDecimal.ONE))
                                .withTenant(new TenantId("001"))));
    }

    private static List<JsonNode> spans(int count) {
        Awaitility.await().atMost(Duration.ofSeconds(20)).until(() -> Zipkin.SPANS.size() >= count);
        return List.copyOf(Zipkin.SPANS);
    }

    private static JsonNode only(List<JsonNode> spans, String kind, String topic) {
        List<JsonNode> found = spans.stream()
                .filter(span -> span.path("kind").asString("").equals(kind))
                .filter(span -> span.path("name").asString("").startsWith(topic + " "))
                .toList();
        assertThat(found).as("%s %s in %s", kind, topic, spans).hasSize(1);
        return found.getFirst();
    }

    private static @Nullable String tag(JsonNode span, String name) {
        return span.path("tags").path(name).asStringOpt().orElse(null);
    }

    @Test
    @DisplayName("설계 7.9 발행부터 수신까지 한 추적이고, 처리 중의 로그에도 이벤트 번호와 추적 번호가 함께 있다")
    void continuesFromPublishToConsume() {
        List<Map<String, String>> logs = new CopyOnWriteArrayList<>();
        handler.work = probe -> logs.add(MDC.getCopyOfContextMap());

        publish("정상");

        List<JsonNode> spans = spans(2);
        JsonNode sent = only(spans, "PRODUCER", TOPIC);
        JsonNode received = only(spans, "CONSUMER", TOPIC);
        assertThat(received.path("traceId")).isEqualTo(sent.path("traceId"));
        assertThat(received.path("parentId")).isEqualTo(sent.path("id"));
        assertThat(spans).allSatisfy(span -> {
            assertThat(tag(span, "moduta.region")).isEqualTo("central");
            assertThat(tag(span, "error")).isNull();
            // Kafka에 물어보지 않고 정해 둔 이름을 쓴다. 물어보면 닿지 않을 때 아웃박스가 오래 멈춘다
            assertThat(span.path("remoteEndpoint").path("serviceName").asString())
                    .isEqualTo("Apache Kafka: moduta");
        });
        assertThat(logs)
                .singleElement()
                .satisfies(log -> assertThat(log)
                        .containsKey("eventId")
                        .containsEntry("traceId", received.path("traceId").asString())
                        .containsEntry("spanId", received.path("id").asString()));
    }

    @Test
    @DisplayName("설계 7.9 처리에 실패해 재시도 토픽으로 옮긴 뒤 다시 처리해도 한 추적이고, 오류의 문구는 남지 않는다")
    void continuesThroughRetryTopic() {
        handler.work = probe -> {
            if (handler.received.size() == 1) {
                throw new DataIntegrityViolationException("Key (login_id)=(hong) already exists");
            }
        };

        publish("재시도");

        List<JsonNode> spans = spans(4);
        JsonNode sent = only(spans, "PRODUCER", TOPIC);
        JsonNode failed = only(spans, "CONSUMER", TOPIC);
        JsonNode moved = only(spans, "PRODUCER", RETRY);
        JsonNode retried = only(spans, "CONSUMER", RETRY);
        assertThat(spans).extracting(span -> span.path("traceId")).containsOnly(sent.path("traceId"));
        assertThat(moved.path("parentId")).isEqualTo(failed.path("id"));
        assertThat(retried.path("parentId")).isEqualTo(moved.path("id"));
        assertThat(tag(failed, "error")).isEqualTo("true");
        assertThat(tag(failed, "exception")).isEqualTo("DataIntegrityViolationException");
        assertThat(tag(moved, "error")).isNull();
        assertThat(tag(retried, "error")).isNull();
        assertThat(spans).allSatisfy(span -> assertThat(span.toString()).doesNotContain("hong", "login_id", "재시도"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"{\"eventId\": hong", "null"})
    @DisplayName("설계 7.9 봉투를 읽지 못했거나 비어 있는 이벤트도 실패로 표시하고, 재시도 없이 옮긴 실패 토픽까지 한 추적이다")
    void marksUnreadableEnvelope(@Nullable String value) {
        kafka.send(TOPIC, "hong", value).join();

        List<JsonNode> spans = spans(3);
        JsonNode sent = only(spans, "PRODUCER", TOPIC);
        JsonNode failed = only(spans, "CONSUMER", TOPIC);
        JsonNode moved = only(spans, "PRODUCER", DEAD_LETTER);
        assertThat(failed.path("parentId")).isEqualTo(sent.path("id"));
        assertThat(moved.path("parentId")).isEqualTo(failed.path("id"));
        assertThat(tag(failed, "error")).isEqualTo("true");
        assertThat(tag(failed, "exception")).isEqualTo("UnreadableEventException");
        assertThat(spans).allSatisfy(span -> assertThat(span.toString()).doesNotContain("hong"));
    }
}
