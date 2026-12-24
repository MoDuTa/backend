package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.OpsAlertEventPort;
import com.moduta.rental.regional.domain.copy.CopyTarget;
import com.moduta.rental.regional.infra.event.publish.dto.OpsAlertRequestedPayload;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OpsAlertEventPublisher implements OpsAlertEventPort {

    private static final Duration VALID = Duration.ofHours(24);
    private static final EventType<OpsAlertRequestedPayload> TYPE =
            new EventType<>("EV-COM-01", 1, OpsAlertRequestedPayload.class);

    private final Outbox outbox;
    private final DeploymentNames names;

    @Override
    public void requestCopyDiffLarge(
            CopyTarget target, int staleCount, int totalCount, OffsetDateTime startedAt, OffsetDateTime now) {
        String tenantId = names.tenantId().orElseThrow().value();
        String causeId = "RNT_COPY_DIFF_LARGE:%s:%s".formatted(tenantId, KoreanTime.of(startedAt.toInstant()));
        OpsAlertRequestedPayload payload = OpsAlertRequestedPayload.builder()
                .alertType("RNT_COPY_DIFF_LARGE")
                .target("ROOT")
                .occurredAt(KoreanTime.of(now.toInstant()))
                .validUntil(KoreanTime.of(now.plus(VALID).toInstant()))
                .priority("URGENT")
                .causeId(causeId)
                .businessId(tenantId)
                .params(Map.of(
                        "tenantId", tenantId,
                        "target", target.name(),
                        "changedCount", staleCount,
                        "totalCount", totalCount))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "ops-alert-requested", causeId, payload).withOccurredAt(now.toInstant()));
    }
}
