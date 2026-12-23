package com.moduta.fieldops.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.fieldops.domain.area.ReleaseAlerts;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-01·09 배정에서 빠진 기사에게 EV-FOP-03을 같은 트랜잭션에서 기록한다. */
@Component
@RequiredArgsConstructor
class OutboxReleaseAlerts implements ReleaseAlerts {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final EventType<JsonNode> ALERT = new EventType<>("EV-FOP-03", 1, JsonNode.class);
    private final Outbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;

    @Override
    public void record(Release r) {
        var payload = json.createObjectNode()
                .put("alertType", "FOP_MANUAL_REASSIGNED")
                .put("priority", "NORMAL")
                .put("targetTenantId", names.tenantId().orElseThrow().value())
                .put("targetUserId", r.driverId())
                .put("businessId", r.taskId())
                .put("causeId", r.taskId() + ":" + r.assignSeq())
                .put("occurredAt", r.occurredAt().withOffsetSameInstant(KST).toString())
                .put("validUntil", r.validUntil().withOffsetSameInstant(KST).toString());
        payload.putObject("params")
                .put("taskId", r.taskId())
                .put("assignSeq", r.assignSeq())
                .put("changeType", "RELEASE")
                .put("cause", r.cause())
                .put("planVersion", r.planVersion())
                .put("oldStationId", r.oldStationId());
        outbox.add(OutboxEvent.of(ALERT, "work-alert-requested", r.taskId(), payload)
                .withOccurredAt(r.occurredAt().toInstant()));
    }
}
