package com.moduta.integration.infra;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.integration.application.AssetPermission;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-ITG-05 관할 지자체 상태 변경 수신 */
@Component
@RequiredArgsConstructor
public class TenantStatusListener {
    private static final EventType<JsonNode> STATUS = new EventType<>("EV-TNT-02", 1, JsonNode.class);
    private final EventProcessor events;
    private final AssetPermission permission;

    @KafkaListener(topics = "central.tenant.status-changed", groupId = "#{@deploymentNames.consumerGroup()}")
    public void handle(EventEnvelope event) {
        if (event.tenantId() == null) throw new MessageConversionException("EV-TNT-02 지자체 번호 누락");
        if (!permission.region().equals(event.tenantId())) return;
        // 알 수 없는 판은 원본을 호출하지 않고 공통 실패 처리로 보낸다.
        if (!event.is(STATUS) || event.schemaVersion() != STATUS.schemaVersion()) {
            events.process(event, STATUS, ignored -> {});
            return;
        }
        if (!permission.region().equals(event.payload().path("tenantId").asString("")))
            throw new MessageConversionException("EV-TNT-02 관할 불일치");
        var source = permission.fetch();
        events.process(event, STATUS, payload -> permission.reconcile(source, payload));
    }
}
