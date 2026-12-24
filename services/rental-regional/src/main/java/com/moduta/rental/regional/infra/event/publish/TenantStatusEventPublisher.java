package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.TenantStatusEventPort;
import com.moduta.rental.regional.infra.event.publish.dto.TenantStatusSavedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class TenantStatusEventPublisher implements TenantStatusEventPort {

    private static final EventType<TenantStatusSavedPayload> TYPE =
            new EventType<>("EV-RNT-13", 1, TenantStatusSavedPayload.class);

    private final Outbox outbox;
    private final DeploymentNames names;

    @Override
    public void publishSaved(long savedChangeNo, OffsetDateTime savedAt) {
        TenantStatusSavedPayload payload = TenantStatusSavedPayload.builder()
                .savedChangeNo(savedChangeNo)
                .savedAt(KoreanTime.of(savedAt.toInstant()))
                .build();
        String tenantId = names.tenantId().orElseThrow().value();
        outbox.add(
                OutboxEvent.of(TYPE, "tenant-status-saved", tenantId, payload).withOccurredAt(savedAt.toInstant()));
    }
}
