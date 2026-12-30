package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.domain.rental.StartedRental;
import com.moduta.rental.regional.infra.event.publish.dto.NotificationRequestedPayload;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class NotificationEventPublisher implements NotificationEventPort {

    private static final EventType<NotificationRequestedPayload> TYPE =
            new EventType<>("EV-RNT-07", 1, NotificationRequestedPayload.class);

    private final Outbox outbox;

    @Override
    public void requestTenantStopped(
            String causeId, OpenRental rental, AppliedTenantStatus<Boolean> applied, OffsetDateTime validUntil) {
        NotificationRequestedPayload payload = NotificationRequestedPayload.builder()
                .alertType("TENANT_STOPPED")
                .targetUserId(rental.userId())
                .occurredAt(KoreanTime.of(applied.appliedAt()))
                .validUntil(KoreanTime.of(validUntil.toInstant()))
                .priority("BULK")
                .causeId(causeId)
                .businessId(rental.rentalId())
                .params(Map.of("tenantStatus", applied.status().name(), "appliedNo", applied.appliedNo()))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "notification-requested", rental.userId(), payload));
    }

    @Override
    public void requestLateConfirmed(String causeId, String userId, StartedRental rental, OffsetDateTime now) {
        OffsetDateTime startedAt = KoreanTime.of(rental.startedAt().toInstant());
        OffsetDateTime dueAt = KoreanTime.of(rental.dueAt().toInstant());
        NotificationRequestedPayload payload = NotificationRequestedPayload.builder()
                .alertType("LATE_CONFIRMED")
                .targetUserId(userId)
                .occurredAt(KoreanTime.of(now.toInstant()))
                .validUntil(dueAt)
                .priority("URGENT")
                .causeId(causeId)
                .businessId(rental.rentalId())
                .params(Map.of("bikeNo", rental.bikeNo(), "startedAt", startedAt, "dueAt", dueAt))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "notification-requested", userId, payload));
    }
}
