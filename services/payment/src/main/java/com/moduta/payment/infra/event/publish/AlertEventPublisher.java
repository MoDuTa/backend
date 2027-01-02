package com.moduta.payment.infra.event.publish;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.payment.application.port.AlertPort;
import com.moduta.payment.infra.event.publish.dto.OpsAlertPayload;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** EV-COM-01 운영 경보 요청. */
@Component
@RequiredArgsConstructor
class AlertEventPublisher implements AlertPort {

    private static final EventType<OpsAlertPayload> OPS_ALERT = new EventType<>("EV-COM-01", 1, OpsAlertPayload.class);
    private static final Duration VALIDITY = Duration.ofHours(24);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final Outbox outbox;

    @Override
    public void requestOpsAlert(OpsAlert alert) {
        OffsetDateTime occurredAt = alert.occurredAt().atZoneSameInstant(KOREA).toOffsetDateTime();
        OpsAlertPayload payload = OpsAlertPayload.builder()
                .alertType(alert.type().name())
                .target("ROOT")
                .occurredAt(occurredAt)
                .validUntil(occurredAt.plus(VALIDITY))
                .priority("URGENT")
                .causeId(alert.type().name() + ":" + alert.businessId())
                .businessId(alert.businessId())
                .params(alert.params())
                .build();
        outbox.add(OutboxEvent.of(OPS_ALERT, "ops-alert-requested", alert.paymentId(), payload)
                .withTenant(new TenantId(alert.tenantId()))
                .withOccurredAt(occurredAt.toInstant()));
    }
}
