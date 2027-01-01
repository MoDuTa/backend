package com.moduta.integration.infra;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.integration.application.CancelWithdrawal;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** EV-ACC-03 탈퇴 취소를 받아 F-ITG-10 P1 탈퇴 취소 후 승계 재요청을 예약한다. */
@Component
@RequiredArgsConstructor
public class WithdrawalCanceledListener {
    private static final EventType<JsonNode> TYPE = new EventType<>("EV-ACC-03", 1, JsonNode.class);

    private final EventProcessor events;
    private final CancelWithdrawal cancel;

    @KafkaListener(topics = "central.account.withdrawal-canceled", groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, data -> cancel.execute(data, event.occurredAt()));
    }
}
