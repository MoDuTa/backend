package com.moduta.report.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.report.application.tenant.ApplyTenantStatusChanged;
import com.moduta.report.application.tenant.ReconcileTenantSnapshot;
import com.moduta.report.application.tenant.dto.ApplyTenantStatusChangedCommand;
import com.moduta.report.application.tenant.dto.ApplyTenantStatusChangedCommand.ChangeType;
import com.moduta.report.infra.event.consume.dto.TenantStatusChangedPayload;
import com.moduta.report.infra.event.consume.dto.TenantStatusChangedPayload.ReservationPayload;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-RPT-08 지자체 운영 종료 반영 Kafka 컨슈머(EV-TNT-02). */
@Component
@RequiredArgsConstructor
public class TenantStatusChangedHandler {

    private static final EventType<TenantStatusChangedPayload> EV_TNT_02 =
            new EventType<>("EV-TNT-02", 1, TenantStatusChangedPayload.class);

    private final EventProcessor events;
    private final ApplyTenantStatusChanged applyTenantStatusChanged;
    private final ReconcileTenantSnapshot reconcileTenantSnapshot;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void onTenantStatusChanged(EventEnvelope event) {
        AtomicBoolean needsReconcile = new AtomicBoolean(false);
        events.process(event, EV_TNT_02, payload -> {
            ApplyTenantStatusChangedCommand command = toCommand(payload);
            if (applyTenantStatusChanged.execute(command)) {
                needsReconcile.set(true);
            }
        });
        if (needsReconcile.get()) {
            reconcileTenantSnapshot.execute();
        }
    }

    private static ApplyTenantStatusChangedCommand toCommand(TenantStatusChangedPayload payload) {
        if (payload.tenantId() == null
                || payload.tenantId().isBlank()
                || payload.changeType() == null
                || payload.changeNo() == null
                || payload.appliedNo() == null
                || payload.operationStatus() == null
                || payload.appliedAt() == null) {
            throw new UnreadableEventException("EV-TNT-02 필수 필드가 누락되었습니다");
        }
        ChangeType changeType;
        TenantStatus operationStatus;
        try {
            changeType = ChangeType.valueOf(payload.changeType());
            operationStatus = TenantStatus.valueOf(payload.operationStatus());
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException("EV-TNT-02 알 수 없는 상태 또는 변경 구분입니다");
        }

        Long reservationNo = null;
        TenantStatus scheduledStatus = null;
        Instant scheduledAt = null;
        ReservationPayload reservation = payload.reservation();
        if (reservation != null) {
            if (reservation.reservationNo() == null
                    || reservation.targetStatus() == null
                    || reservation.effectiveAt() == null) {
                throw new UnreadableEventException("EV-TNT-02 예정 필드가 누락되었습니다");
            }
            try {
                reservationNo = reservation.reservationNo();
                scheduledStatus = TenantStatus.valueOf(reservation.targetStatus());
                scheduledAt = reservation.effectiveAt().toInstant();
            } catch (IllegalArgumentException e) {
                throw new UnreadableEventException("EV-TNT-02 알 수 없는 예정 상태입니다");
            }
        }

        return ApplyTenantStatusChangedCommand.builder()
                .changeType(changeType)
                .changeNo(payload.changeNo())
                .appliedNo(payload.appliedNo())
                .operationStatus(operationStatus)
                .appliedAt(payload.appliedAt().toInstant())
                .reservationNo(reservationNo)
                .scheduledStatus(scheduledStatus)
                .scheduledAt(scheduledAt)
                .build();
    }
}
