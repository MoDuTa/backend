package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.infra.event.publish.dto.NotificationRequestedPayload;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class NotificationEventPublisher implements NotificationEventPort {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");
    private static final EventType<NotificationRequestedPayload> TYPE =
            new EventType<>("EV-RNT-07", 1, NotificationRequestedPayload.class);

    private final Outbox outbox;

    @Override
    public void requestTenantStopped(
            String causeId, OpenRental rental, AppliedTenantStatus<Boolean> applied, OffsetDateTime validUntil) {
        NotificationRequestedPayload payload = NotificationRequestedPayload.builder()
                .alertType("TENANT_STOPPED")
                .targetUserId(rental.userId())
                .occurredAt(applied.appliedAt().atZone(KOREA).toOffsetDateTime())
                .validUntil(validUntil)
                .priority("BULK")
                .causeId(causeId)
                .businessId(rental.rentalId())
                .params(Map.of("tenantStatus", applied.status().name(), "appliedNo", applied.appliedNo()))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "notification-requested", rental.userId(), payload));
    }
}
