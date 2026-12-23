package com.moduta.common.event.consume;

import com.moduta.common.event.EventEnvelope;
import java.lang.reflect.Type;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.support.converter.ConversionException;
import org.springframework.kafka.support.converter.MessagingMessageConverter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** 메시지를 {@link EventEnvelope}로 바꿔 처리기에 넘긴다. 읽지 못하면 재시도 없이 실패 토픽으로 간다. */
final class EventEnvelopeConverter extends MessagingMessageConverter {

    private final JsonMapper json;

    EventEnvelopeConverter(JsonMapper json) {
        this.json = json;
    }

    @Override
    protected Object extractAndConvertValue(ConsumerRecord<?, ?> record, @Nullable Type type) {
        if (type != EventEnvelope.class) {
            return super.extractAndConvertValue(record, type);
        }
        try {
            return json.readValue(String.valueOf(record.value()), EventEnvelope.class);
        } catch (JacksonException e) {
            throw new ConversionException("이벤트 봉투를 읽지 못했습니다", record, UnreadableEventException.at("봉투 형식 오류", e));
        }
    }
}
