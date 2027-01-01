package com.moduta.billing.infra.event.publish;

import com.moduta.billing.application.port.AlertPort;
import com.moduta.billing.infra.event.publish.dto.OperatorAlertPayload;
import com.moduta.billing.infra.event.publish.dto.OpsAlertPayload;
import com.moduta.billing.infra.event.publish.dto.UserAlertPayload;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** EV-BIL-03 알림 요청과 EV-COM-01 운영 경보 요청. */
@Component
@RequiredArgsConstructor
class AlertEventPublisher implements AlertPort {

    private static final EventType<UserAlertPayload> USER_ALERT =
            new EventType<>("EV-BIL-03", 1, UserAlertPayload.class);
    private static final EventType<OperatorAlertPayload> OPERATOR_ALERT =
            new EventType<>("EV-BIL-03", 1, OperatorAlertPayload.class);
    private static final EventType<OpsAlertPayload> OPS_ALERT = new EventType<>("EV-COM-01", 1, OpsAlertPayload.class);
    private static final String OPERATOR_ROLE = "BILLING_OPERATOR";
    private static final Duration OPERATOR_ALERT_VALIDITY = Duration.ofHours(24);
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
    public void requestOperatorAlert(OperatorAlert alert) {
        OffsetDateTime occurredAt = toKoreanTime(alert.occurredAt());
        @Nullable AssignAction action = alert.action();
        OperatorAlertPayload payload = OperatorAlertPayload.builder()
                .alertType(alert.type().name())
                .target("BILLING_OPERATOR")
                .targetRoles(List.of(OPERATOR_ROLE))
                .targetTenantId(alert.tenantId())
                .assigneeId(alert.assigneeId())
                .assigneeVersion(alert.assigneeVersion())
                .assignSeq(alert.assignSeq())
                .assignAction(action == null ? null : action.name())
                .previousAssigneeId(alert.previousAssigneeId())
                .occurredAt(occurredAt)
                .validUntil(occurredAt.plus(OPERATOR_ALERT_VALIDITY))
                .priority("NORMAL")
                .causeId(alert.caseId())
                .businessId(alert.caseId())
                .params(alert.params())
                .build();
        add(OutboxEvent.of(OPERATOR_ALERT, "alert-requested", alert.caseId(), payload), alert.tenantId(), occurredAt);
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
        add(OutboxEvent.of(OPS_ALERT, "ops-alert-requested", alert.causeId(), payload), alert.tenantId(), occurredAt);
    }

    private <T> void add(OutboxEvent<T> event, @Nullable String tenantId, OffsetDateTime occurredAt) {
        OutboxEvent<T> timed = event.withOccurredAt(occurredAt.toInstant());
        outbox.add(tenantId == null ? timed : timed.withTenant(new TenantId(tenantId)));
    }

    private static OffsetDateTime toKoreanTime(OffsetDateTime time) {
        return time.atZoneSameInstant(KOREA).toOffsetDateTime();
    }
}
