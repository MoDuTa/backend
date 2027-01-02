package com.moduta.tenant.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.tenant.application.tenant.RecordGatewayEvidence;
import com.moduta.tenant.domain.tenant.GatewayEvidence.*;
import java.time.*;
import java.time.format.DateTimeParseException;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** F-TNT-12 정리 확인. 지자체와 발행 계약을 확인하고 증빙에 필요한 필드만 전달한다. */
@Component
@RequiredArgsConstructor
public class GatewayEvidenceHandler {
    private final EventProcessor events;
    private final RecordGatewayEvidence recordEvidence;

    @KafkaListener(topics = "central.infra.gateway-routes-verified")
    public void verified(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (!matches(event, key)) return;
        events.process(event, new EventType<>("EV-INF-04", 1, JsonNode.class), p -> {
            Key scope = scope(p);
            Type type = choice(p, "verificationType", Type.class);
            boolean never = type == Type.NEVER_DEPLOYED;
            if (never != (scope.verifyRound() == null)
                    || (!never && !p.path("deploymentEvidenceId").isNull()))
                throw invalid("verifyRound/deploymentEvidenceId");
            Instant verifiedAt = time(p, "verifiedAt");
            var results = p.path("gatewayResults");
            if (!results.isArray() || results.size() != 2) throw invalid("gatewayResults");
            Pod a = pod(results.get(0), type, verifiedAt);
            Pod b = pod(results.get(1), type, verifiedAt);
            if (a.podUid().equals(b.podUid()) || !a.configVersion().equals(b.configVersion()))
                throw invalid("podUid/configVersion");
            recordEvidence.execute(
                    scope,
                    new Completion(
                            type,
                            text(p, "observationId"),
                            never ? text(p, "deploymentEvidenceId") : null,
                            List.of(a, b),
                            verifiedAt));
        });
    }

    @KafkaListener(topics = "central.infra.gateway-routes-invalidated")
    public void invalidated(
            @Payload EventEnvelope event,
            @Header(value = KafkaHeaders.RECEIVED_KEY, required = false) @Nullable String key) {
        if (!matches(event, key)) return;
        events.process(
                event,
                new EventType<>("EV-INF-05", 1, JsonNode.class),
                p -> recordEvidence.execute(
                        scope(p), new Invalidation(choice(p, "reason", Reason.class), time(p, "invalidatedAt"))));
    }

    private static boolean matches(EventEnvelope event, @Nullable String key) {
        String tenant = text(event.payload(), "tenantId");
        if (key == null
                || !key.matches("(?!000)[0-9]{3}")
                || event.tenantId() == null
                || !event.tenantId().matches("(?!000)[0-9]{3}")
                || !tenant.matches("(?!000)[0-9]{3}")) throw invalid("tenantId");
        return key.equals(event.tenantId()) && key.equals(tenant);
    }

    private static Key scope(JsonNode p) {
        return new Key(
                text(p, "tenantId"),
                positive(p, "endAppliedNo"),
                text(p, "evidenceId"),
                p.path("verifyRound").isNull() ? null : positive(p, "verifyRound"));
    }

    private static Pod pod(JsonNode p, Type type, Instant verifiedAt) {
        String uid = text(p, "podUid");
        String version = text(p, "configVersion");
        if (uid.matches("(?Us).*\\s.*")
                || version.matches("(?Us).*\\s.*")
                || p.size() != 9
                || time(p, "checkedAt").isAfter(verifiedAt)
                || !integer(p, "regionalDetailStatus", 410)
                || !integer(p, "regionalForwardCount", 0)
                || !integer(p, "centralDetailStatus", type.status)
                || !p.path("centralRouteVerified").isBoolean()
                || !p.path("centralRouteVerified").asBoolean()
                || !p.path("otherTenantsPassed").isBoolean()
                || !p.path("otherTenantsPassed").asBoolean()
                || (type.responseCode == null
                        ? !p.path("centralResponseCode").isNull()
                        : !type.responseCode.equals(text(p, "centralResponseCode")))) throw invalid("gatewayResults");
        return new Pod(uid, version, 410, 0, true, type.status, type.responseCode, true, text(p, "checkedAt"));
    }

    private static boolean integer(JsonNode p, String field, int expected) {
        var value = p.path(field);
        return value.isIntegralNumber() && value.canConvertToInt() && value.asInt() == expected;
    }

    private static long positive(JsonNode p, String field) {
        var value = p.path(field);
        if (!value.isIntegralNumber()
                || !value.canConvertToLong()
                || value.asLong() < 1
                || value.asLong() > 9_007_199_254_740_991L) throw invalid(field);
        return value.asLong();
    }

    private static String text(JsonNode p, String field) {
        var value = p.path(field);
        if (!value.isString() || value.asString().isBlank() || value.asString().indexOf(0) >= 0) throw invalid(field);
        return value.asString();
    }

    private static <E extends Enum<E>> E choice(JsonNode p, String field, Class<E> type) {
        String value = text(p, field);
        for (E option : type.getEnumConstants()) if (option.name().equals(value)) return option;
        throw invalid(field);
    }

    private static Instant time(JsonNode p, String field) {
        String value = text(p, field);
        if (value.matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?\\+09:00")) {
            try {
                return OffsetDateTime.parse(value).toInstant();
            } catch (DateTimeParseException ignored) {
                // 원문은 오류에 남기지 않는다.
            }
        }
        throw invalid(field);
    }

    private static UnreadableEventException invalid(String field) {
        return new UnreadableEventException("Gateway 검증 증빙 형식 오류: " + field);
    }
}
