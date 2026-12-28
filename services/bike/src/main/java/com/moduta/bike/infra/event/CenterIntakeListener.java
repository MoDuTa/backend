package com.moduta.bike.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-BIK-09 입고 완료 통지 수신 */
@Component
@RequiredArgsConstructor
public class CenterIntakeListener {
    private static final EventType<JsonNode> TYPE = new EventType<>("EV-FOP-02", 1, JsonNode.class);
    private final com.moduta.bike.application.ReceiveCenterIntake intake;
    private final EventProcessor events;
    private final DeploymentNames names;

    @KafkaListener(
            topics = "#{@regionTopics.of('field-ops','center-intake-completed')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        String region = names.tenantId().orElseThrow().value();
        if (!event.is(TYPE) || event.schemaVersion() != 1) throw new IllegalArgumentException("입고 통지 형식");
        if (!region.equals(event.tenantId())) {
            intake.execute(event, event.payload());
            return;
        }
        events.process(event, TYPE, data -> intake.execute(event, data));
    }
}
