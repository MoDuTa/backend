package com.moduta.tenant.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.tenant.application.tenant.RecordDeploymentCancellation;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-TNT-19 운영 중지·종료 예정 적용 E4. EV-INF-03 배포 중단 결과를 대조한다. */
@Component
@RequiredArgsConstructor
public class DeploymentCancellationHandler {
    private final EventProcessor events;
    private final RecordDeploymentCancellation cancellation;

    @KafkaListener(topics = "central.infra.deployment-cancel-result")
    public void handle(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        String tenant = text(event.payload(), "tenantId");
        if (key == null || !validTenant(key) || !validTenant(event.tenantId()) || !validTenant(tenant))
            throw new UnreadableEventException("EV-INF-03 지자체 번호 오류");
        if (!key.equals(event.tenantId()) || !key.equals(tenant)) return;
        events.process(event, new EventType<>("EV-INF-03", 1, JsonNode.class), payload -> {
            String job = text(payload, "jobId");
            String request = text(payload, "requestEventId");
            if (!job.matches("[a-zA-Z0-9_-]{1,40}")
                    || !request.matches("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"))
                throw new UnreadableEventException("EV-INF-03 작업 또는 요청 번호 오류");
            String result = text(payload, "result");
            var reason = payload.path("failureReason");
            boolean hasReason = reason.isString() && !reason.asString().isBlank();
            boolean valid = switch (result) {
                case "CANCELLED", "ALREADY_COMPLETED" -> reason.isNull();
                case "ALREADY_FAILED" -> reason.isNull() || hasReason;
                case "CANCEL_FAILED" -> hasReason;
                default -> false;
            };
            if (!valid) throw new UnreadableEventException("EV-INF-03 결과 또는 사유 오류");
            cancellation.execute(
                    key,
                    job,
                    UUID.fromString(request),
                    result,
                    hasReason ? reason.asString() : null,
                    checkedAt(payload));
        });
    }

    private static boolean validTenant(@Nullable String id) {
        return id != null && id.matches("(?!000)[0-9]{3}");
    }

    private static String text(JsonNode payload, String field) {
        var value = payload.path(field);
        if (!value.isString()) throw new UnreadableEventException("EV-INF-03 필드 오류 " + field);
        return value.asString();
    }

    private static OffsetDateTime checkedAt(JsonNode payload) {
        String value = text(payload, "checkedAt");
        if (value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,6})?\\+09:00")) {
            try {
                return OffsetDateTime.parse(value);
            } catch (DateTimeParseException ignored) {
                // 다음 오류에 수신 원문을 포함하지 않는다.
            }
        }
        throw new UnreadableEventException("EV-INF-03 확인 시각 오류");
    }
}
