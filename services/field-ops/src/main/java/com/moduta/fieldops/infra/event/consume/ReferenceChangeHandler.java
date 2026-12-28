package com.moduta.fieldops.infra.event.consume;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.fieldops.application.copy.ApplyCopy;
import com.moduta.fieldops.application.copy.ApplyTenantSnapshot;
import com.moduta.fieldops.domain.copy.CopyTarget;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 지역 센터·대여소와 중앙 기사 계정·지자체 상태 변경 수신. */
@Component
@RequiredArgsConstructor
public class ReferenceChangeHandler {
    private final EventProcessor events;
    private final DeploymentNames names;
    private final ApplyCopy apply;
    private final ApplyTenantSnapshot applyTenant;

    @KafkaListener(topics = "#{@regionTopics.of('bike','maintenance-center-changed')}")
    public void center(EventEnvelope event) {
        handle(event, "EV-BIK-02", CopyTarget.CENTER);
    }

    @KafkaListener(
            topics = {
                "#{@regionTopics.of('station','station-changed')}",
                "#{@regionTopics.of('station','station-changed-bulk')}"
            })
    public void station(EventEnvelope event) {
        handle(event, "EV-STN-01", CopyTarget.STATION);
    }

    @KafkaListener(topics = "central.account.driver-status-changed")
    public void driver(EventEnvelope event) {
        handle(event, "EV-ACC-05", CopyTarget.DRIVER);
    }

    @KafkaListener(topics = "central.tenant.status-changed")
    public void tenant(EventEnvelope event) {
        if (event.tenantId() == null) throw new UnreadableEventException("사본 지자체 누락");
        if (!names.tenantId().orElseThrow().value().equals(event.tenantId())) return;
        events.process(event, new EventType<>("EV-TNT-02", 1, JsonNode.class), row -> applyTenant.execute(row, true));
    }

    private void handle(EventEnvelope event, String code, CopyTarget target) {
        if (event.tenantId() == null) throw new UnreadableEventException("사본 지자체 누락");
        events.process(event, new EventType<>(code, 1, JsonNode.class), row -> apply.execute(target, row));
    }
}
