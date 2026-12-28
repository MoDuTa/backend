package com.moduta.fieldops.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.fieldops.application.port.RelocationEvents;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-07 대여소 작업 완료 시 EV-FOP-01을 같은 트랜잭션의 아웃박스에 기록한다. */
@Component
@RequiredArgsConstructor
class OutboxRelocationEvents implements RelocationEvents {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final EventType<JsonNode> RELOCATION_COMPLETED = new EventType<>("EV-FOP-01", 1, JsonNode.class);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;

    @Override
    public void record(Completed event) {
        String tenantId = names.tenantId().orElseThrow().value();
        var payload = json.createObjectNode()
                .put("tenantId", tenantId)
                .put("visitId", event.visitId())
                .put("stationId", event.stationId())
                .put(
                        "completedAt",
                        event.completedAt().withOffsetSameInstant(KST).toString())
                .put("deployedQty", event.deployedQty())
                .put("collectedQty", event.collectedQty());
        outbox.add(OutboxEvent.of(RELOCATION_COMPLETED, "relocation-completed", event.visitId(), payload)
                .withOccurredAt(event.completedAt().toInstant()));
    }
}
