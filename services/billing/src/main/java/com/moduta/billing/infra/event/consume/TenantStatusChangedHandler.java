package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.copy.ApplyTenantStatus;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.billing.infra.event.consume.dto.TenantStatusChangedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.tenant.TenantReservation;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-02 지자체 상태 변경을 받아 F-BIL-22 지자체 상태 사본 갱신을 부른다. */
@Component
@RequiredArgsConstructor
public class TenantStatusChangedHandler {

    private static final EventType<TenantStatusChangedPayload> TYPE =
            new EventType<>("EV-TNT-02", 1, TenantStatusChangedPayload.class);

    private final EventProcessor events;
    private final ApplyTenantStatus applyTenantStatus;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyTenantStatus.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toUpdate(tenantId, payload))));
    }

    private static TenantStatusUpdate toUpdate(String tenantId, TenantStatusChangedPayload payload) {
        return TenantStatusUpdate.fromEvent(
                tenantId,
                payload.getChangeType(),
                payload.getChangeNo(),
                TenantStatusUpdate.applied(
                        payload.getAppliedNo(),
                        payload.getOperationStatus(),
                        payload.getAppliedAt(),
                        isPurchaseAllowed(payload.getFlags())),
                toReservation(payload.getReservation()));
    }

    private static @Nullable TenantReservation<Boolean> toReservation(
            TenantStatusChangedPayload.@Nullable Reservation reservation) {
        return reservation == null
                ? null
                : TenantStatusUpdate.reservation(
                        reservation.getReservationNo(),
                        reservation.getTargetStatus(),
                        reservation.getEffectiveAt(),
                        isPurchaseAllowed(reservation.getFlags()));
    }

    private static @Nullable Boolean isPurchaseAllowed(TenantStatusChangedPayload.@Nullable Flags flags) {
        return flags == null ? null : flags.getPurchaseAllowed();
    }
}
