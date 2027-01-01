package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.application.port.NotificationEventPort;
import com.moduta.rental.regional.domain.lock.DenyReason;
import com.moduta.rental.regional.domain.outage.CommOutage;
import com.moduta.rental.regional.domain.rental.OpenRental;
import com.moduta.rental.regional.domain.rental.RideEnd;
import com.moduta.rental.regional.domain.rental.StartedRental;
import com.moduta.rental.regional.infra.event.publish.dto.NotificationRequestedPayload;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class NotificationEventPublisher implements NotificationEventPort {

    private static final EventType<NotificationRequestedPayload> TYPE =
            new EventType<>("EV-RNT-07", 1, NotificationRequestedPayload.class);

    private final Outbox outbox;
    private final DeploymentNames names;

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

    @Override
    public void requestReturnDone(
            Notice notice,
            RideEnd end,
            @Nullable Integer feeAmount,
            @Nullable OffsetDateTime lockReceivedAt,
            OffsetDateTime judgedAt) {
        // 값이 null인 항목도 담으므로 Map.of를 쓰지 않는다
        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("returnStationId", end.returnStationId());
        params.put("endedAt", KoreanTime.of(end.endedAt().toInstant()));
        params.put("feeAmount", feeAmount);
        params.put("lockReceivedAt", lockReceivedAt == null ? null : KoreanTime.of(lockReceivedAt.toInstant()));
        requestUrgent("RETURN_DONE", notice, params, judgedAt);
    }

    @Override
    public void requestReturnDenied(Notice notice, DenyReason reason, boolean isSessionDiscarded, OffsetDateTime now) {
        requestUrgent(
                "RETURN_DENIED",
                notice,
                Map.of("denyReason", reason.name(), "isSessionDiscarded", isSessionDiscarded),
                now);
    }

    @Override
    public void requestLockIncomplete(Notice notice, String bikeNo, OffsetDateTime now) {
        requestUrgent("LOCK_INCOMPLETE", notice, Map.of("bikeNo", bikeNo), now);
    }

    @Override
    public void requestDueSoon(Notice notice, OffsetDateTime dueAt, OffsetDateTime now) {
        requestNormal("DUE_SOON", notice, Map.of("dueAt", KoreanTime.of(dueAt.toInstant())), now);
    }

    @Override
    public void requestOverdueStarted(
            Notice notice, OffsetDateTime dueAt, @Nullable OffsetDateTime theftConvertAt, OffsetDateTime now) {
        // 값이 null인 항목도 담으므로 Map.of를 쓰지 않는다
        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("dueAt", KoreanTime.of(dueAt.toInstant()));
        params.put("theftConvertAt", theftConvertAt == null ? null : KoreanTime.of(theftConvertAt.toInstant()));
        requestNormal("OVERDUE_STARTED", notice, params, now);
    }

    @Override
    public void requestTheftSoon(Notice notice, OffsetDateTime theftConvertAt, OffsetDateTime now) {
        requestNormal("THEFT_SOON", notice, Map.of("theftConvertAt", KoreanTime.of(theftConvertAt.toInstant())), now);
    }

    @Override
    public void requestTheftConverted(
            Notice notice,
            RideEnd end,
            @Nullable Integer feeAmount,
            OffsetDateTime reportableUntil,
            OffsetDateTime now) {
        // 값이 null인 항목도 담으므로 Map.of를 쓰지 않는다
        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("endedAt", KoreanTime.of(end.endedAt().toInstant()));
        params.put("feeAmount", feeAmount);
        params.put("reportableUntil", KoreanTime.of(reportableUntil.toInstant()));
        requestNormal("THEFT_CONVERTED", notice, params, now);
    }

    @Override
    public void requestAdminChecking(Notice notice, String bikeNo, OffsetDateTime now) {
        requestNormal("ADMIN_CHECKING", notice, Map.of("rentRequestId", notice.rentalId(), "bikeNo", bikeNo), now);
    }

    @Override
    public void requestCommOutage(String causeId, CommOutage outage, OffsetDateTime validUntil, OffsetDateTime now) {
        String tenantId = names.tenantId().orElseThrow().value();
        NotificationRequestedPayload payload = NotificationRequestedPayload.builder()
                .alertType("COMM_OUTAGE")
                .targetTenantId(tenantId)
                .targetRoles(List.of("TENANT_MASTER", "TENANT_GENERAL"))
                .occurredAt(KoreanTime.of(now.toInstant()))
                .validUntil(KoreanTime.of(validUntil.toInstant()))
                .priority("NORMAL")
                .causeId(causeId)
                .businessId(String.valueOf(outage.outageId()))
                .params(Map.of(
                        "startedAt",
                        KoreanTime.of(outage.startedAt().toInstant()),
                        "lostBikeCount",
                        outage.lostBikeCount()))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "notification-requested", tenantId, payload));
    }

    private void requestUrgent(
            String alertType, Notice notice, Map<String, @Nullable Object> params, OffsetDateTime occurredAt) {
        request("URGENT", alertType, notice, params, occurredAt);
    }

    private void requestNormal(
            String alertType, Notice notice, Map<String, @Nullable Object> params, OffsetDateTime occurredAt) {
        request("NORMAL", alertType, notice, params, occurredAt);
    }

    private void request(
            String priority,
            String alertType,
            Notice notice,
            Map<String, @Nullable Object> params,
            OffsetDateTime occurredAt) {
        NotificationRequestedPayload payload = NotificationRequestedPayload.builder()
                .alertType(alertType)
                .targetUserId(notice.userId())
                .occurredAt(KoreanTime.of(occurredAt.toInstant()))
                .validUntil(KoreanTime.of(notice.validUntil().toInstant()))
                .priority(priority)
                .causeId(notice.causeId())
                .businessId(notice.rentalId())
                .params(params)
                .build();
        outbox.add(OutboxEvent.of(TYPE, "notification-requested", notice.userId(), payload));
    }
}
