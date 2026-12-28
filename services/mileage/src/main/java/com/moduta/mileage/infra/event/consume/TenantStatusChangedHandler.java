package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.target.ApplyTenantStatusChanged;
import com.moduta.mileage.application.target.ApplyTenantStatusChanged.Command;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-TNT-02 지자체 상태 변경을 받아 F-MIL-05 지자체 상태 사본·이력 갱신과 대여소 대상 재판정을 실행한다. */
@Component
@RequiredArgsConstructor
public class TenantStatusChangedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-TNT-02", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final ApplyTenantStatusChanged applyTenantStatusChanged;

    @KafkaListener(topics = "central.tenant.status-changed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> applyTenantStatusChanged.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        String tenantId = event.tenantId();
        if (tenantId == null || !tenantId.equals(payload.tenantId())) {
            throw new UnreadableEventException("EV-TNT-02 봉투와 본문의 tenantId가 다릅니다: " + event.eventId());
        }
        if (payload.changeType() == null || payload.changeNo() == null) {
            throw new UnreadableEventException("EV-TNT-02 changeType 또는 changeNo가 누락되었습니다: " + event.eventId());
        }
        TenantStatus currentStatus = parseStatus(payload.operationStatus());
        Boolean earnAllowed = payload.flags() == null ? null : payload.flags().isRentalAllowed();

        ReservationPayload res = payload.reservation();
        Long reservationNo = res == null ? null : res.reservationNo();
        TenantStatus scheduledStatus = res == null ? null : parseStatus(res.targetStatus());
        Boolean scheduledEarnAllowed =
                (res == null || res.flags() == null) ? null : res.flags().isRentalAllowed();
        java.time.Instant scheduledAt = (res == null || res.effectiveAt() == null)
                ? null
                : res.effectiveAt().toInstant();

        return new Command(
                tenantId,
                payload.changeType(),
                payload.changeNo(),
                payload.appliedNo(),
                payload.previousAppliedNo(),
                currentStatus,
                earnAllowed,
                payload.appliedAt() == null ? null : payload.appliedAt().toInstant(),
                reservationNo,
                scheduledStatus,
                scheduledEarnAllowed,
                scheduledAt);
    }

    private static @Nullable TenantStatus parseStatus(@Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return TenantStatus.valueOf(raw);
        } catch (IllegalArgumentException e) {
            throw new UnreadableEventException("EV-TNT-02 알 수 없는 지자체 상태: " + raw);
        }
    }

    record Payload(
            @Nullable String tenantId,
            @Nullable String changeType,
            @Nullable Long changeNo,
            @Nullable Long appliedNo,
            @Nullable Long previousAppliedNo,
            @Nullable String operationStatus,
            @Nullable FlagsPayload flags,
            @Nullable OffsetDateTime appliedAt,
            @Nullable ReservationPayload reservation) {}

    record FlagsPayload(@Nullable Boolean isRentalAllowed) {}

    record ReservationPayload(
            @Nullable Long reservationNo,
            @Nullable String targetStatus,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable FlagsPayload flags) {}
}
