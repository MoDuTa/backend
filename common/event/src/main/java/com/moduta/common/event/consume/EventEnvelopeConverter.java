package com.moduta.common.event.consume;

import com.moduta.common.event.EventEnvelope;
import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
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
    private final ObservationRegistry observations;

    EventEnvelopeConverter(JsonMapper json, ObservationRegistry observations) {
        this.json = json;
        this.observations = observations;
    }

    @Override
    protected Object extractAndConvertValue(ConsumerRecord<?, ?> record, @Nullable Type type) {
        if (type != EventEnvelope.class) {
            return super.extractAndConvertValue(record, type);
        }
        @Nullable EventEnvelope event;
        try {
            event = json.readValue(String.valueOf(record.value()), EventEnvelope.class);
        } catch (JacksonException e) {
            throw unreadable(record, UnreadableEventException.at("봉투 형식 오류", e));
        }
        // 값이 없거나 JSON null이면 예외 없이 null이 된다. 그대로 넘기면 모르는 오류로 보고 재시도한다
        if (event == null) {
            throw unreadable(record, new UnreadableEventException("봉투가 비어 있습니다"));
        }
        return event;
    }

    /** Spring Kafka는 리스너를 부른 뒤에만 수신 기록을 끝낸다. 여기서 끝내지 않으면 실패한 이벤트가 추적에 남지 않는다(디렉터리 설계 7.9). */
    private ConversionException unreadable(ConsumerRecord<?, ?> record, UnreadableEventException cause) {
        Observation receiving = observations.getCurrentObservation();
        if (receiving != null) {
            receiving.error(cause);
            receiving.stop();
        }
        return new ConversionException("이벤트 봉투를 읽지 못했습니다", record, cause);
    }
}
