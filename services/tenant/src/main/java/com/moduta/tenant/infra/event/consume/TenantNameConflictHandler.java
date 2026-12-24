package com.moduta.tenant.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.topic.ConsumerTopicNames;
import com.moduta.tenant.application.tenant.ResolveTenantNameConflict;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-TNT-15 지자체 기본 정보 목록 조회 E3. EV-STN-03 이름 사본 충돌 통지의 발신 지역을 확인한다. */
@Component
@RequiredArgsConstructor
public class TenantNameConflictHandler {
    private static final EventType<JsonNode> TYPE = new EventType<>("EV-STN-03", 1, JsonNode.class);
    private final EventProcessor events;
    private final DeploymentNames names;
    private final ResolveTenantNameConflict resolve;

    @KafkaListener(topics = "#{@regionTopics.of('station','tenant-name-conflict')}")
    public void handle(
            @Payload EventEnvelope event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        String id = event.tenantId();
        if (id == null || !id.matches("[0-9]{3}") || id.equals("000")) {
            throw new UnreadableEventException("EV-STN-03 봉투의 지자체 번호 오류");
        }
        // 잘못 전달된 통지로 관할 지역의 정상 통지까지 중복 처리하지 않도록 먼저 거른다.
        if (!id.equals(key)
                || !matchesTopic(id, topic)
                || !event.payload().path("tenantId").isString()
                || !id.equals(event.payload().path("tenantId").asString())) return;

        events.process(event, TYPE, payload -> {
            var number = payload.path("infoChangeNo");
            if (!number.isIntegralNumber()
                    || !number.canConvertToLong()
                    || number.asLong() < 1
                    || number.asLong() > 9_007_199_254_740_991L) {
                throw new UnreadableEventException("EV-STN-03 정보 변경 번호 오류");
            }
            resolve.execute(new ResolveTenantNameConflict.Command(id, number.asLong(), event.eventId()));
        });
    }

    private boolean matchesTopic(String id, String topic) {
        String source = id + ".station.tenant-name-conflict";
        if (topic.equals(source)) return true;
        String retry = source + ConsumerTopicNames.retrySuffix(names.consumerGroup());
        return topic.equals(retry)
                || (topic.startsWith(retry + "-")
                        && topic.substring(retry.length() + 1).matches("[0-9]+"));
    }
}
