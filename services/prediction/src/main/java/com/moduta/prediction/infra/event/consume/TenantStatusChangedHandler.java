package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.prediction.application.copy.ApplyTenantStatus;
import com.moduta.prediction.domain.copy.TenantStatusUpdate;
import com.moduta.prediction.infra.event.consume.dto.TenantStatusChangedPayload;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-02 지자체 상태 변경을 받아 F-PRD-04 예측 대상 사본 반영을 부른다. */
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
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toChange(payload))));
    }

    private static TenantStatusChange<Boolean> toChange(TenantStatusChangedPayload payload) {
        TenantStatusChangedPayload.@Nullable Reservation reservation = payload.getReservation();
        return TenantStatusUpdate.fromEvent(
                payload.getChangeType(),
                payload.getChangeNo(),
                TenantStatusUpdate.applied(
                        payload.getAppliedNo(), payload.getOperationStatus(), payload.getAppliedAt()),
                reservation == null
                        ? null
                        : TenantStatusUpdate.reservation(
                                reservation.getReservationNo(),
                                reservation.getTargetStatus(),
                                reservation.getEffectiveAt()));
    }
}
