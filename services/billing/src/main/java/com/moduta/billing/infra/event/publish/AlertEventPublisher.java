package com.moduta.billing.infra.event.publish;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.infra.event.publish.dto.OpsAlertPayload;
import com.moduta.billing.infra.event.publish.dto.UserAlertPayload;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** EV-BIL-03 알림 요청과 EV-COM-01 운영 경보 요청. */
@Component
@RequiredArgsConstructor
class AlertEventPublisher implements AlertPort {

    private static final EventType<UserAlertPayload> USER_ALERT =
            new EventType<>("EV-BIL-03", 1, UserAlertPayload.class);
    private static final EventType<OpsAlertPayload> OPS_ALERT = new EventType<>("EV-COM-01", 1, OpsAlertPayload.class);
    private static final Duration OPS_ALERT_VALIDITY = Duration.ofHours(24);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final Outbox outbox;

    @Override
    public void requestUserAlert(UserAlert alert) {
        OffsetDateTime occurredAt = toKoreanTime(alert.occurredAt());
        UserAlertPayload payload = UserAlertPayload.builder()
                .alertType(alert.type().name())
                .target("USER")
                .targetUserId(alert.userId())
                .occurredAt(occurredAt)
                .validUntil(occurredAt.plus(alert.type().getValidity()))
                .priority(alert.type().getPriority())
                .causeId(alert.causeId())
                .businessId(alert.businessId())
                .params(alert.params())
                .build();
        outbox.add(OutboxEvent.of(USER_ALERT, "alert-requested", alert.userId(), payload)
                .withTenant(new TenantId(alert.tenantId()))
                .withOccurredAt(occurredAt.toInstant()));
    }

    @Override
    public void requestOpsAlert(OpsAlert alert) {
        OffsetDateTime occurredAt = toKoreanTime(alert.occurredAt());
        OpsAlertPayload payload = OpsAlertPayload.builder()
                .alertType(alert.type().name())
                .target("ROOT")
                .occurredAt(occurredAt)
                .validUntil(occurredAt.plus(OPS_ALERT_VALIDITY))
                .priority("URGENT")
                .causeId(alert.causeId())
                .businessId(alert.businessId())
                .params(alert.params())
                .build();
        OutboxEvent<OpsAlertPayload> event = OutboxEvent.of(OPS_ALERT, "ops-alert-requested", alert.causeId(), payload)
                .withOccurredAt(occurredAt.toInstant());
        @Nullable String tenantId = alert.tenantId();
        outbox.add(tenantId == null ? event : event.withTenant(new TenantId(tenantId)));
    }

    private static OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toOffsetDateTime();
    }
}
