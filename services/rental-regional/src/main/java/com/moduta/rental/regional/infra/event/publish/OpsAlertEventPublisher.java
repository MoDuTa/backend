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
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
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
        request(
                "RNT_COPY_DIFF_LARGE",
                startedAt,
                Map.of("target", target.name(), "changedCount", staleCount, "totalCount", totalCount),
                now);
    }

    @Override
    public void requestCopySyncFailed(CopyTarget target, OffsetDateTime failedSince, OffsetDateTime now) {
        request(
                "RNT_COPY_SYNC_FAILED",
                failedSince,
                Map.of("target", target.name(), "failedSince", KoreanTime.of(failedSince.toInstant())),
                now);
    }

    @Override
    public void requestFeeApplyDelay(int pendingCount, OffsetDateTime oldestConfirmedAt, OffsetDateTime now) {
        request(
                "RNT_FEE_APPLY_DELAY",
                now,
                Map.of("pendingCount", pendingCount, "oldestConfirmedAt", KoreanTime.of(oldestConfirmedAt.toInstant())),
                now);
    }

    /** @param startedAt 원인 번호에 넣을 시작 시각. 지자체와 함께 같은 원인을 가린다 */
    private void request(String alertType, OffsetDateTime startedAt, Map<String, Object> details, OffsetDateTime now) {
        String tenantId = names.tenantId().orElseThrow().value();
        String causeId = "%s:%s:%s"
                .formatted(
                        alertType,
                        tenantId,
                        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(KoreanTime.of(startedAt.toInstant())));
        Map<String, Object> params = new LinkedHashMap<>(details);
        params.put("tenantId", tenantId);
        OpsAlertRequestedPayload payload = OpsAlertRequestedPayload.builder()
                .alertType(alertType)
                .target("ROOT")
                .occurredAt(KoreanTime.of(now.toInstant()))
                .validUntil(KoreanTime.of(now.plus(VALID).toInstant()))
                .priority("URGENT")
                .causeId(causeId)
                .businessId(tenantId)
                .params(params)
                .build();
        outbox.add(OutboxEvent.of(TYPE, "ops-alert-requested", causeId, payload).withOccurredAt(now.toInstant()));
    }
}
