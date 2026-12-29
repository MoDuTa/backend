package com.moduta.bike.infra.event;

import com.moduta.bike.application.ApplyRestriction;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.*;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
public class RestrictionListener {
    private final DeploymentNames names;
    private final EventProcessor events;
    private final ApplyRestriction apply;

    @KafkaListener(
            topics = "#{@regionTopics.of('rental','bike-restriction-requested')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        if (!names.tenantId().orElseThrow().value().equals(event.tenantId())) return;
        events.process(event, new EventType<>("EV-RNT-10", 1, JsonNode.class), apply::execute);
    }
}
