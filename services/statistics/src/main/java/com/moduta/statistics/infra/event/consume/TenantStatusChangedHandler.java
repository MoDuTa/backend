package com.moduta.statistics.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.aggregate.ReflectTenantStatusChanged;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantStatusChangedCommand;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-02 지자체 상태 변경을 받아 F-STT-03 통계 사전 집계 반영 3단계를 실행한다. */
@Component
@RequiredArgsConstructor
public class TenantStatusChangedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-TNT-02", 1, Payload.class);
    private static final Set<String> ALLOWED_CHANGE_TYPES = Set.of("SCHEDULE", "REPLACE", "CANCEL", "APPLY");

    private final StatisticsEventReader eventReader;
    private final ReflectTenantStatusChanged reflectTenantStatusChanged;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> reflectTenantStatusChanged.execute(toCommand(event, payload)));
    }

    private static ReflectTenantStatusChangedCommand toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.matches("[0-9]{3}") || !tenantId.equals(payload.tenantId())) {
            throw new UnreadableEventException("EV-TNT-02 봉투와 본문의 tenantId가 올바르지 않습니다: " + event.eventId());
        }
        String changeType = payload.changeType();
        if (changeType == null
                || !ALLOWED_CHANGE_TYPES.contains(changeType)
                || payload.changeNo() == null
                || payload.appliedNo() == null
                || payload.appliedNo() < 1
                || payload.changeNo() < payload.appliedNo()
                || payload.operationStatus() == null
                || payload.appliedAt() == null) {
            throw new UnreadableEventException("EV-TNT-02 필수 필드가 누락되었거나 올바르지 않습니다: " + event.eventId());
        }
        TenantStatus operationStatus = parseStatus(payload.operationStatus());

        Long reservationNo = null;
        TenantStatus scheduledStatus = null;
        Instant scheduledAt = null;
        ReservationPayload reservation = payload.reservation();
        if (reservation != null) {
            if (reservation.reservationNo() == null
                    || reservation.targetStatus() == null
                    || reservation.effectiveAt() == null) {
                throw new UnreadableEventException("EV-TNT-02 reservation 필수 필드가 누락되었습니다: " + event.eventId());
            }
            reservationNo = reservation.reservationNo();
            scheduledStatus = parseStatus(reservation.targetStatus());
            scheduledAt = reservation.effectiveAt().toInstant();
        }

        return ReflectTenantStatusChangedCommand.builder()
                .tenantId(tenantId)
                .changeType(changeType)
                .changeNo(payload.changeNo())
                .appliedNo(payload.appliedNo())
                .previousAppliedNo(payload.previousAppliedNo())
                .operationStatus(operationStatus)
                .appliedAt(payload.appliedAt().toInstant())
                .reservationNo(reservationNo)
                .scheduledStatus(scheduledStatus)
                .scheduledAt(scheduledAt)
                .build();
    }

    private static TenantStatus parseStatus(String raw) {
        try {
            return TenantStatus.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException("EV-TNT-02 알 수 없는 지자체 상태입니다: " + raw);
        }
    }

    record Payload(
            @Nullable String tenantId,
            @Nullable String changeType,
            @Nullable Long changeNo,
            @Nullable Long appliedNo,
            @Nullable Long previousAppliedNo,
            @Nullable String operationStatus,
            @Nullable OffsetDateTime appliedAt,
            @Nullable ReservationPayload reservation) {}

    record ReservationPayload(
            @Nullable Long reservationNo,
            @Nullable String targetStatus,
            @Nullable OffsetDateTime effectiveAt) {}
}
