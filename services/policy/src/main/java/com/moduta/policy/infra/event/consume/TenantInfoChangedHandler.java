package com.moduta.policy.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.policy.application.operating.ApplyTenantInfo;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-POL-16 지자체 변경 반영과 정기 대조. EV-TNT-03 정정본도 현재 이름과 정보 변경 번호를 담는다. */
@Component
@RequiredArgsConstructor
public class TenantInfoChangedHandler {
    private static final EventType<JsonNode> CHANGED = new EventType<>("EV-TNT-03", 1, JsonNode.class);
    private final EventProcessor events;
    private final ApplyTenantInfo apply;

    @KafkaListener(topics = "central.tenant.info-changed")
    public void handle(EventEnvelope event) {
        events.process(event, CHANGED, payload -> {
            var id = payload.path("tenantId");
            var name = payload.path("tenantName");
            var number = payload.path("infoChangeNo");
            if (!id.isString()
                    || !id.asString().equals(event.tenantId())
                    || !name.isString()
                    || !number.isIntegralNumber()
                    || !number.canConvertToLong()
                    || !payload.path("changedFields").isArray())
                throw new UnreadableEventException("EV-TNT-03 지자체 정보 형식 또는 관할 오류");
            ApplyTenantInfo.Info info;
            try {
                info = new ApplyTenantInfo.Info(id.asString(), name.asString(), number.asLong());
            } catch (IllegalArgumentException e) {
                throw new UnreadableEventException("EV-TNT-03 지자체 기본 정보 오류");
            }
            apply.execute(info);
        });
    }
}
