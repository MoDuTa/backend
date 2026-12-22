package com.moduta.common.event.topic;

import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.support.LoggingProducerListener;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 재시도·실패 토픽으로 옮긴 이벤트를 세고, 실패 토픽으로 간 것은 오류 로그로 남긴다(디렉터리 설계 7.9). */
final class FailedEventListener extends LoggingProducerListener<Object, Object> {

    private final MeterRegistry meters;
    private final JsonMapper json;
    private final String consumerGroup;

    FailedEventListener(MeterRegistry meters, JsonMapper json, String consumerGroup) {
        this.meters = meters;
        this.json = json;
        this.consumerGroup = consumerGroup;
        // 이벤트 내용에는 개인정보가 있을 수 있어 보내기 실패 로그에 넣지 않는다
        setIncludeContents(false);
    }

    @Override
    public void onSuccess(ProducerRecord<Object, Object> record, @Nullable RecordMetadata metadata) {
        if (!ConsumerTopicNames.isRetryOrDeadLetter(record.topic(), consumerGroup)) {
            return;
        }
        boolean isDeadLetter = ConsumerTopicNames.isDeadLetter(record.topic(), consumerGroup);
        meters.counter("moduta.event.moved", "topic", record.topic(), "to", isDeadLetter ? "dlt" : "retry")
                .increment();
        if (isDeadLetter) {
            logger.error("이벤트를 처리하지 못해 실패 토픽으로 옮겼습니다: " + record.topic() + " " + describe(record.value()));
        }
    }

    private String describe(@Nullable Object value) {
        try {
            JsonNode envelope = json.readTree(String.valueOf(value));
            return envelope.path("eventType").asString("") + " "
                    + envelope.path("eventId").asString("");
        } catch (JacksonException e) {
            return "(봉투를 읽지 못함)";
        }
    }
}
