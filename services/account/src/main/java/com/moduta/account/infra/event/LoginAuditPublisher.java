package com.moduta.account.infra.event;

import com.moduta.account.application.port.LoginAudit;
import com.moduta.account.domain.SessionState;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Instant;
import lombok.*;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** F-ACC-03 로그인. EV-ACC-06 감사 기록을 세션 교체 트랜잭션에 함께 넣는다. */
@Component
@RequiredArgsConstructor
public class LoginAuditPublisher implements LoginAudit {
    private static final EventType<Payload> AUDIT_RECORDED = new EventType<>("EV-ACC-06", 1, Payload.class);
    private final Outbox outbox;
    private final BusinessNumbers numbers;

    @Getter
    @Builder
    public static final class Payload {
        private final String auditId;
        private final String action;
        private final String actorType;
        private final String actorId;
        private final @Nullable String actorRole;
        private final String targetAccountId;
        private final @Nullable String tenantId;
        private final String result = "SUCCESS";
        private final @Nullable String requestId;
    }

    @Override
    public void record(SessionState state, Instant occurredAt) {
        changed("LOGIN", state.accountId(), state.roleCode(), state.accountId(), state.tenantId(), occurredAt);
    }

    @Override
    public void changed(
            String action,
            String actorId,
            String actorRole,
            String target,
            @Nullable String tenantId,
            Instant occurredAt) {
        publish(action, "USER", actorId, actorRole, target, tenantId, occurredAt);
    }

    @Override
    public void systemChanged(String action, String target, Instant occurredAt) {
        publish(action, "SYSTEM", "central.account", null, target, null, occurredAt);
    }

    private void publish(
            String action,
            String actorType,
            String actorId,
            @Nullable String actorRole,
            String target,
            @Nullable String tenantId,
            Instant occurredAt) {
        var payload = Payload.builder()
                .actorType(actorType)
                .action(action)
                .auditId(numbers.next())
                .actorId(actorId)
                .actorRole(actorRole)
                .targetAccountId(target)
                .tenantId(tenantId)
                .requestId(LogContext.requestId())
                .build();
        var event = OutboxEvent.of(AUDIT_RECORDED, "audit-recorded", payload.getAuditId(), payload)
                .withOccurredAt(occurredAt);
        if (tenantId != null) event = event.withTenant(new TenantId(tenantId));
        outbox.add(event);
    }
}
