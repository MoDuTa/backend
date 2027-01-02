package com.moduta.prediction.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.prediction.application.port.OpsAlertPort;
import com.moduta.prediction.domain.export.ExportType;
import com.moduta.prediction.domain.refresh.AlertedCall;
import com.moduta.prediction.domain.refresh.CallAlert;
import com.moduta.prediction.infra.KoreanTime;
import com.moduta.prediction.infra.event.publish.dto.OpsAlertPayload;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** EV-COM-01 운영 경보 요청(D-PRD-36). */
@Component
@RequiredArgsConstructor
class AlertEventPublisher implements OpsAlertPort {

    private static final EventType<OpsAlertPayload> OPS_ALERT = new EventType<>("EV-COM-01", 1, OpsAlertPayload.class);
    private static final Duration VALIDITY = Duration.ofHours(24);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final BusinessNumbers numbers;

    @Override
    public void requestRefreshAlert(
            CallAlert alert, OffsetDateTime baseAt, OffsetDateTime closedAt, List<AlertedCall> calls) {
        request(
                alertType(alert),
                alert == CallAlert.RECOVERED ? "NORMAL" : "URGENT",
                KoreanTime.of(baseAt).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                closedAt,
                OpsAlertPayload.Params.builder()
                        .tenantId(tenantId())
                        .apis(calls.stream().map(AlertEventPublisher::api).toList())
                        .build());
    }

    @Override
    public void requestExportAlert(ExportType type, LocalDate targetDate, OffsetDateTime failedAt) {
        request(
                "PRD_EXPORT_FAILED",
                "NORMAL",
                type.name() + ":" + targetDate,
                failedAt,
                OpsAlertPayload.Params.builder()
                        .tenantId(tenantId())
                        .exportType(type.name())
                        .targetDate(targetDate)
                        .build());
    }

    private void request(
            String alertType, String priority, String businessId, OffsetDateTime time, OpsAlertPayload.Params params) {
        OffsetDateTime occurredAt = KoreanTime.of(time);
        String causeId = numbers.next();
        OpsAlertPayload payload = OpsAlertPayload.builder()
                .alertType(alertType)
                .target("ROOT")
                .occurredAt(occurredAt)
                .validUntil(occurredAt.plus(VALIDITY))
                .priority(priority)
                .causeId(causeId)
                .businessId(businessId)
                .params(params)
                .build();
        outbox.add(OutboxEvent.of(OPS_ALERT, "ops-alert-requested", causeId, payload)
                .withOccurredAt(occurredAt.toInstant()));
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }

    private static String alertType(CallAlert alert) {
        return switch (alert) {
            case STOPPED -> "PRD_REFRESH_STOPPED";
            case RECOVERED -> "PRD_REFRESH_RECOVERED";
            case FIRST_FAILED -> "PRD_FIRST_REFRESH_FAILED";
        };
    }

    private static OpsAlertPayload.Api api(AlertedCall call) {
        boolean isFirstFailed = call.alert() == CallAlert.FIRST_FAILED;
        return OpsAlertPayload.Api.builder()
                .api(call.api().name())
                .lastSuccessBaseAt(isFirstFailed ? null : korean(call.lastSuccessBaseAt()))
                .firstFailedBaseAt(isFirstFailed ? korean(call.firstFailedBaseAt()) : null)
                .reason(call.reason())
                .build();
    }

    private static @Nullable OffsetDateTime korean(@Nullable OffsetDateTime time) {
        return time == null ? null : KoreanTime.of(time);
    }
}
