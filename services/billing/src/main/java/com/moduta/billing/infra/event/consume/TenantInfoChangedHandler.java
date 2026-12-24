package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.copy.ApplyTenantName;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.infra.event.consume.dto.TenantInfoChangedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-03 지자체 정보 변경을 받아 F-BIL-22의 지자체 이름 사본을 고친다. */
@Component
@RequiredArgsConstructor
public class TenantInfoChangedHandler {

    private static final EventType<TenantInfoChangedPayload> TYPE =
            new EventType<>("EV-TNT-03", 1, TenantInfoChangedPayload.class);

    private final EventProcessor events;
    private final ApplyTenantName applyTenantName;

    @KafkaListener(topics = "central.tenant.info-changed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyTenantName.execute(PayloadReader.read(
                        event,
                        payload.getTenantId(),
                        tenantId -> TenantName.of(tenantId, payload.getTenantName(), payload.getInfoChangeNo()))));
    }
}
