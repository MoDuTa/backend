package com.moduta.integration.infra;

import com.moduta.common.event.*;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.integration.application.*;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@RequiredArgsConstructor
public class WithdrawalListener {
    private final EventProcessor events;
    private final AssetPermission permission;
    private final ConfirmWithdrawal confirm;

    @KafkaListener(
            topics = "central.account.withdrawal-confirmed-region-#{@deploymentNames.tenantId().orElseThrow().value()}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(
            EventEnvelope event,
            @org.springframework.messaging.handler.annotation.Header(
                            org.springframework.kafka.support.KafkaHeaders.RECEIVED_TOPIC)
                    String topic) {
        if (!permission.region().equals(event.tenantId())
                || !topic.equals("central.account.withdrawal-confirmed-region-" + permission.region())) return;
        events.process(event, new EventType<>("EV-ACC-04", 1, JsonNode.class), confirm::execute);
    }
}
