package com.moduta.policy.application.terms;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.terms.TermsLedger.Audit;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-05 약관 변경·F-POL-06 관리자 이력 조회에서 거절한 접근을 별도 트랜잭션으로 남긴다. */
@Service
@RequiredArgsConstructor
public class AuditDeniedAccess {
    private final Outbox outbox;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void execute(
            CurrentUser actor,
            String apiId,
            String reason,
            @Nullable String versionId,
            @Nullable String reservationId,
            @Nullable String targetTenantId) {
        var tenant = actor.tenantId();
        var audit = new Audit(
                "ACCESS_DENIED",
                actor.userId(),
                actor.role().name(),
                tenant == null ? null : tenant.value(),
                apiId,
                Objects.requireNonNull(LogContext.requestId()),
                targetTenantId == null ? "TERMS" : "LOCAL",
                targetTenantId,
                null,
                null,
                null,
                versionId,
                reservationId,
                reason);
        var event =
                OutboxEvent.of(new EventType<>("EV-POL-02", 1, Audit.class), "audit-recorded", actor.userId(), audit);
        outbox.add(targetTenantId == null ? event : event.withTenant(new TenantId(targetTenantId)));
    }
}
