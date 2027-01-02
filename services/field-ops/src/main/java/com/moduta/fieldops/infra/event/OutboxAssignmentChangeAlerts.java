package com.moduta.fieldops.infra.event;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.fieldops.application.port.AssignmentChangeAlerts;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-FOP-09 배정 변경 이력 한 건에 대응하는 EV-FOP-03 아웃박스 기록기. */
@Component
@RequiredArgsConstructor
class OutboxAssignmentChangeAlerts implements AssignmentChangeAlerts {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final EventType<JsonNode> ALERT = new EventType<>("EV-FOP-03", 1, JsonNode.class);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final JsonMapper json;

    @Override
    public void record(ChangeAlert a) {
        String alertType = resolveAlertType(a.changeType());
        ObjectNode payload = json.createObjectNode()
                .put("alertType", alertType)
                .put("priority", "NORMAL")
                .put("targetTenantId", names.tenantId().orElseThrow().value())
                .put("targetUserId", a.driverId())
                .put("businessId", a.taskId())
                .put("causeId", a.taskId() + ":" + a.assignSeq())
                .put("occurredAt", a.occurredAt().withOffsetSameInstant(KST).toString())
                .put("validUntil", a.validUntil().withOffsetSameInstant(KST).toString());

        ObjectNode params = payload.putObject("params")
                .put("taskId", a.taskId())
                .put("assignSeq", a.assignSeq())
                .put("changeType", a.changeType())
                .put("cause", a.cause())
                .put("planVersion", a.planVersion());
        if ("QUANTITY".equals(a.changeType())) {
            if (a.oldQty() != null) {
                params.put("oldQty", a.oldQty());
            }
            if (a.newQty() != null) {
                params.put("newQty", a.newQty());
            }
        }
        if (a.oldStationId() != null) {
            params.put("oldStationId", a.oldStationId());
        }
        if (a.newStationId() != null) {
            params.put("newStationId", a.newStationId());
        }

        outbox.add(OutboxEvent.of(ALERT, "work-alert-requested", a.taskId(), payload)
                .withOccurredAt(a.occurredAt().toInstant()));
    }

    private static String resolveAlertType(String changeType) {
        if ("DESTINATION".equals(changeType)) {
            return "FOP_DESTINATION_CHANGED";
        }
        if ("QUANTITY".equals(changeType)) {
            return "FOP_QUANTITY_CHANGED";
        }
        // ASSIGN(건너뛰기 뒤 재배정 포함) / RELEASE는 기존 알림 종류 코드(안) 사용 (notification과 최종 코드 정합 예정)
        return "FOP_MANUAL_REASSIGNED";
    }
}
