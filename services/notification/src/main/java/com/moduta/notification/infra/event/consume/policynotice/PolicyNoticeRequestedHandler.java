package com.moduta.notification.infra.event.consume.policynotice;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.topic.ConsumerTopicNames;
import com.moduta.notification.application.policynotice.ApplyPolicyNotice;
import com.moduta.notification.application.policynotice.ApplyPolicyNotice.Command;
import com.moduta.notification.application.policynotice.ApplyPolicyNotice.Publication;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-NTF-06 약관·정책 변경 공지 자동 게시·내림. EV-POL-04의 출처와 예약별 업무 키를 확인한다. */
@Component
@RequiredArgsConstructor
public class PolicyNoticeRequestedHandler {
    private static final String TOPIC = "central.policy.notice-requested";
    private static final EventType<JsonNode> REQUEST = new EventType<>("EV-POL-04", 1, JsonNode.class);
    private static final Pattern ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private final DeploymentNames names;
    private final EventProcessor events;
    private final ApplyPolicyNotice apply;

    @KafkaListener(topics = TOPIC)
    public void handle(
            @Payload EventEnvelope event,
            @Header(KafkaHeaders.RECEIVED_TOPIC) String topic,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        String retry = TOPIC + ConsumerTopicNames.retrySuffix(names.consumerGroup());
        if (!TOPIC.equals(topic)
                && !topic.equals(retry)
                && !(topic.startsWith(retry + "-")
                        && topic.substring(retry.length() + 1).matches("[0-9]+"))) {
            throw new UnreadableEventException("EV-POL-04의 발행 토픽이 올바르지 않습니다");
        }
        events.process(event, REQUEST, payload -> apply.execute(command(payload, event.tenantId(), key)));
    }

    private static Command command(JsonNode payload, @Nullable String tenant, @Nullable String key) {
        var region = payload.path("tenantId");
        boolean validScope = tenant == null
                ? "TERMS".equals(key)
                        && "TERMS".equals(text(payload, "documentType"))
                        && (region.isNull() || region.isMissingNode())
                : "LOCAL".equals(text(payload, "documentType"))
                        && tenant.matches("[0-9]{3}")
                        && !tenant.equals("000")
                        && tenant.equals(key)
                        && tenant.equals(text(payload, "tenantId"));
        String reservation = text(payload, "reservationId");
        String version = text(payload, "versionId");
        var change = payload.path("changeNo");
        String action = text(payload, "noticeAction");
        if (!validScope
                || !ID.matcher(reservation).matches()
                || !ID.matcher(version).matches()
                || !change.isIntegralNumber()
                || !change.canConvertToLong()
                || change.asLong() < 1
                || change.asLong() > 9_007_199_254_740_991L
                || !Set.of("PUBLISH", "REPLACE", "REMOVE").contains(action)) {
            throw new UnreadableEventException("EV-POL-04의 관할 또는 업무 키가 올바르지 않습니다");
        }
        if ("REMOVE".equals(action)) {
            var reason = payload.path("removeReason");
            if (!reason.isMissingNode()
                    && !reason.isNull()
                    && !"CANCELLED".equals(reason.asString(""))
                    && !(tenant != null && "TENANT_ENDED".equals(reason.asString("")))) {
                throw new UnreadableEventException("EV-POL-04의 내림 사유가 올바르지 않습니다");
            }
            return new Command(reservation, version, change.asLong(), action, tenant, null);
        }
        return new Command(
                reservation, version, change.asLong(), action, tenant, publication(payload, version, tenant));
    }

    private static @Nullable Publication publication(JsonNode payload, String version, @Nullable String tenant) {
        String summary = text(payload, "summary");
        String kind = text(payload, "changeKind");
        String ref = text(payload, "documentRef");
        if (summary.isBlank()
                || !Set.of("GENERAL", "ADVERSE").contains(kind)
                || !ref.equals("/policy/documents/" + version)) return null;
        OffsetDateTime effective;
        try {
            effective = OffsetDateTime.parse(text(payload, "effectiveAt"));
        } catch (DateTimeParseException invalid) {
            return null;
        }
        if (effective.getYear() < 1 || effective.getYear() > 9999) return null;
        String name = text(payload, "tenantName");
        String title = tenant == null ? "플랫폼 약관 변경 안내" : (name.isBlank() ? "" : name + " ") + "운영 정책 변경 안내";
        String body = "ADVERSE".equals(kind) ? "[불리한 변경] " + summary : summary;
        return new Publication(title, body, effective, ref);
    }

    private static String text(JsonNode payload, String field) {
        var value = payload.path(field);
        return value.isString() ? value.asString() : "";
    }
}
