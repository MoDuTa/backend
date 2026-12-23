package com.moduta.station.config;

import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.station.infra.event.consume.TenantChangeHandler.NAME_TOPIC;
import static com.moduta.station.infra.event.consume.TenantChangeHandler.STATUS_TOPIC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.moduta.common.core.deployment.DeploymentNames;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.converter.MessageConversionException;

/** F-STN-12 지자체 상태·정보 변경 반영. 브로커 송신 결과만 대체해 실패 통지 보관을 검증한다. */
class TenantEventConfigurationTest {
    @ParameterizedTest
    @ValueSource(strings = {STATUS_TOPIC, NAME_TOPIC})
    @DisplayName("F-STN-12 형식 오류 원문과 사유를 관할 실패 토픽에서 확인해야 처리 완료한다")
    void requiresFailureTopicAcknowledgement(String topic) {
        var names = DeploymentNames.region("station", SEOUL);
        KafkaOperations<Object, Object> producer = mock();
        Consumer<Object, Object> consumer = mock();
        MessageListenerContainer container = mock();
        ArgumentCaptor<ProducerRecord<Object, Object>> sent = ArgumentCaptor.captor();
        when(producer.send(sent.capture()))
                .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("브로커 연결 실패")))
                .thenReturn(CompletableFuture.completedFuture(null));
        var handler = TenantEventConfiguration.errorHandler(producer, names);
        var original = new ConsumerRecord<>(topic, 1, 17L, "001", "{\"tenantId\":\"001\",\"schemaVersion\":2}");
        var failure = new ListenerExecutionFailedException(
                "통지 수신 실패", new MessageConversionException("지원하지 않는 schemaVersion"));

        assertThat(handler.handleOne(failure, original, consumer, container)).isFalse();
        assertThat(handler.handleOne(failure, original, consumer, container)).isTrue();
        assertThat(sent.getAllValues()).hasSize(2);
        for (var record : sent.getAllValues()) {
            assertThat(record.topic()).isEqualTo(topic + "-station-001-dlt");
            assertThat(record.key()).isEqualTo(original.key());
            assertThat(record.value()).isEqualTo(original.value());
            byte[] reason = record.headers()
                    .lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE)
                    .value();
            assertThat(new String(reason, StandardCharsets.UTF_8)).contains("schemaVersion");
        }
    }
}
