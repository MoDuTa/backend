package com.moduta.fieldops.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.fieldops.application.port.NotFoundAlerts;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-08 미발견 보고 장기 미회수 반영 완료 시 EV-FOP-03 관리자 참고 알림을 아웃박스에 기록한다. */
@Component
@RequiredArgsConstructor
class OutboxNotFoundAlerts implements NotFoundAlerts {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final EventType<JsonNode> ALERT = new EventType<>("EV-FOP-03", 1, JsonNode.class);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;

    @Override
    public void record(NotFound alert) {
        String tenantId = names.tenantId().orElseThrow().value();
        var payload = json.createObjectNode()
                .put("alertType", "FOP_BIKE_NOT_FOUND")
                .put("priority", "NORMAL")
                .put("targetTenantId", tenantId)
                .put("businessId", alert.notFoundId())
                .put("causeId", alert.notFoundId())
                .put("occurredAt", alert.occurredAt().withOffsetSameInstant(KST).toString())
                .put("validUntil", alert.validUntil().withOffsetSameInstant(KST).toString());
        payload.putArray("targetRoles").add("TENANT_MASTER").add("TENANT_GENERAL");
        var params = payload.putObject("params")
                .put("notFoundId", alert.notFoundId())
                .put("visitId", alert.visitId())
                .put("driverId", alert.driverId())
                .put("bikeNo", alert.bikeNo());
        if (alert.reportId() != null) {
            params.put("reportId", alert.reportId());
        } else {
            params.putNull("reportId");
        }
        outbox.add(OutboxEvent.of(ALERT, "work-alert-requested", alert.notFoundId(), payload)
                .withOccurredAt(alert.occurredAt().toInstant()));
    }
}
