package com.moduta.fieldops.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.fieldops.application.port.CenterIntakeEvents;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-08·11 정비센터 입고 확정 시 EV-FOP-02를 같은 트랜잭션의 아웃박스에 기록한다. */
@Component
@RequiredArgsConstructor
class OutboxCenterIntakeEvents implements CenterIntakeEvents {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final EventType<JsonNode> CENTER_INTAKE_COMPLETED = new EventType<>("EV-FOP-02", 1, JsonNode.class);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;

    @Override
    public void record(Completed event) {
        String tenantId = names.tenantId().orElseThrow().value();
        var payload = json.createObjectNode()
                .put("tenantId", tenantId)
                .put("intakeId", event.intakeId())
                .put("bikeNo", event.bikeNo())
                .put("centerId", event.centerId())
                .put(
                        "completedAt",
                        event.completedAt().withOffsetSameInstant(KST).toString());
        outbox.add(OutboxEvent.of(CENTER_INTAKE_COMPLETED, "center-intake-completed", event.bikeNo(), payload)
                .withOccurredAt(event.completedAt().toInstant()));
    }
}
