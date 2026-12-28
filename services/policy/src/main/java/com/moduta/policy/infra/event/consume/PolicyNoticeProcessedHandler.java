package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.policy.application.notice.CompleteNotice;
import com.moduta.policy.domain.PolicyIds;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-POL-05·07·08·16 공지 완료 확인. EV-NTF-01의 작업과 처리 결과를 확인한다. */
@Component
@RequiredArgsConstructor
public class PolicyNoticeProcessedHandler {
    private static final EventType<JsonNode> PROCESSED = new EventType<>("EV-NTF-01", 1, JsonNode.class);
    private final EventProcessor events;
    private final CompleteNotice complete;

    @KafkaListener(topics = "central.notification.policy-notice-processed")
    public void handle(EventEnvelope event) {
        events.process(event, PROCESSED, payload -> complete.execute(command(payload)));
    }

    private static CompleteNotice.Command command(JsonNode payload) {
        String reservation = payload.path("reservationId").asString("");
        String version = payload.path("versionId").asString("");
        var number = payload.path("changeNo");
        String action = payload.path("noticeAction").asString("");
        if (!PolicyIds.isValid(reservation)
                || !PolicyIds.isValid(version)
                || !number.isIntegralNumber()
                || !number.canConvertToLong()
                || number.asLong() < 1
                || number.asLong() > 9_007_199_254_740_991L
                || !Set.of("PUBLISH", "REPLACE", "REMOVE").contains(action)
                || !Set.of("DONE", "IGNORED").contains(payload.path("result").asString(""))) {
            throw new UnreadableEventException("EV-NTF-01 공지 업무 키 또는 처리 결과가 올바르지 않습니다");
        }
        try {
            var processed = OffsetDateTime.parse(payload.path("processedAt").asString(""));
            return new CompleteNotice.Command(reservation, version, number.asLong(), action, processed);
        } catch (DateTimeParseException e) {
            throw new UnreadableEventException("EV-NTF-01 최초 처리 시각이 올바르지 않습니다");
        }
    }
}
