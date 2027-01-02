package com.moduta.account.application.manualcheck;

import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** F-ACC-31 수동 확인 건 조회·배정, F-ACC-25·26 기사 중지·시민 탈퇴 결과 재확인. 실제 변경과 같은 트랜잭션에 EV-ACC-06만 기록한다. */
@Component
@RequiredArgsConstructor
public class ManualCheckAudit {
    private final BusinessNumbers numbers;
    private final Outbox outbox;

    record Audit(
            String auditId,
            String action,
            String actorType,
            String actorId,
            String actorRole,
            String manualCheckId,
            @Nullable String targetAccountId,
            @Nullable String tenantId,
            String result,
            String reason,
            @Nullable String requestId) {
        @Override
        public String toString() {
            return "Audit[" + action + "]";
        }
    }

    void record(
            StaffActor actor,
            String action,
            String checkId,
            @Nullable String assignee,
            @Nullable String tenant,
            String reason,
            Instant now) {
        record(actor, action, checkId, assignee, tenant, "SUCCESS", reason, now);
    }

    public void record(
            StaffActor actor,
            String action,
            String checkId,
            @Nullable String targetAccountId,
            @Nullable String tenant,
            String result,
            String reason,
            Instant now) {
        var audit = new Audit(
                numbers.next(),
                action,
                "USER",
                actor.id(),
                actor.role(),
                checkId,
                targetAccountId,
                tenant,
                result,
                reason,
                LogContext.requestId());
        var event = OutboxEvent.of(
                        new EventType<>("EV-ACC-06", 1, Audit.class), "audit-recorded", audit.auditId(), audit)
                .withOccurredAt(now);
        if (tenant != null) event = event.withTenant(new TenantId(tenant));
        outbox.add(event);
    }
}
