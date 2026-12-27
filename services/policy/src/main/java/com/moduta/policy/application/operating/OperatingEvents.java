package com.moduta.policy.application.operating;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.common.web.user.CurrentUser;
import com.moduta.policy.application.operating.OperatingLedger.Change;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** F-POL-07·08·11 지자체 정책 변경, 취소, 감사, 공지 요청을 원장과 함께 아웃박스에 넣는다. */
@Component
@RequiredArgsConstructor
class OperatingEvents {
    private static final String POLICY_TOPIC = "local-policy-changed";
    private static final EventType<ObjectNode> CHANGED = new EventType<>("EV-POL-01", 1, ObjectNode.class);
    private static final EventType<ObjectNode> AUDIT = new EventType<>("EV-POL-02", 1, ObjectNode.class);
    private static final EventType<ObjectNode> CANCELLED = new EventType<>("EV-POL-03", 1, ObjectNode.class);
    private static final EventType<ObjectNode> NOTICE = new EventType<>("EV-POL-04", 1, ObjectNode.class);

    private final JsonMapper json;
    private final Outbox outbox;

    void changed(Change change, @Nullable String previousId) {
        LocalVersion version = change.version();
        ObjectNode payload = version.rule().deepCopy();
        payload.set("products", version.products());
        payload.put("tenantId", change.tenantId());
        payload.put("changeNo", change.number());
        payload.put("changeAction", change.action());
        payload.put("versionId", version.versionId());
        payload.put("previousVersionId", previousId);
        payload.put("reservationId", version.reservationId());
        payload.put("effectiveAt", time(version.effectiveAt()));
        enqueue(change, CHANGED, POLICY_TOPIC, payload);
    }

    void cancelled(Change change, @Nullable String replacement) {
        ObjectNode payload = json.createObjectNode();
        payload.put("tenantId", change.tenantId());
        payload.put("changeNo", change.number());
        payload.put("changeAction", replacement == null ? "CANCEL" : "REPLACE");
        payload.put("versionId", change.version().versionId());
        payload.put("reservationId", change.version().reservationId());
        payload.put("effectiveAt", time(change.version().effectiveAt()));
        payload.put("cancelledAt", time(change.at()));
        payload.put("replacedByVersionId", replacement);
        payload.putNull("endedAt");
        enqueue(change, CANCELLED, POLICY_TOPIC, payload);
    }

    void notice(Change change, String action, @Nullable String previousId, @Nullable String tenantName) {
        LocalVersion version = change.version();
        boolean remove = "REMOVE".equals(action);
        ObjectNode payload = json.createObjectNode();
        payload.put("documentType", "LOCAL");
        payload.put("tenantId", change.tenantId());
        payload.put("tenantName", tenantName);
        payload.put("reservationId", version.reservationId());
        payload.put("versionId", version.versionId());
        payload.put("changeNo", change.number());
        payload.put("noticeAction", action);
        payload.put("previousVersionId", previousId);
        payload.put("effectiveAt", remove ? null : time(version.effectiveAt()));
        payload.put("changeKind", remove ? null : version.changeKind());
        payload.put("summary", remove ? null : version.summary());
        payload.put("documentRef", remove ? null : "/policy/documents/" + version.versionId());
        payload.put("removeReason", remove ? "CANCELLED" : null);
        enqueue(change, NOTICE, "notice-requested", payload);
    }

    private void enqueue(Change change, EventType<ObjectNode> type, String topic, ObjectNode payload) {
        outbox.add(OutboxEvent.of(type, topic, change.tenantId(), payload)
                .withTenant(new TenantId(change.tenantId()))
                .withOccurredAt(change.at().toInstant()));
    }

    UUID audit(CurrentUser actor, Change change) {
        ObjectNode payload = json.createObjectNode();
        payload.put("actorId", actor.userId());
        payload.put("actorRole", actor.role().name());
        TenantId membership = actor.tenantId();
        payload.put("actorTenantId", membership == null ? null : membership.value());
        payload.put("apiId", change.apiId());
        payload.put("requestId", Objects.requireNonNullElse(LogContext.requestId(), change.id()));
        payload.put("documentType", "LOCAL");
        payload.put("tenantId", change.tenantId());
        payload.put("versionId", change.version().versionId());
        payload.put("auditType", "CHANGE");
        payload.put("changeId", change.id());
        payload.put("changeAction", change.action());
        payload.put("changeNo", change.number());
        payload.put("reservationId", change.version().reservationId());
        payload.putNull("deniedReason");
        return outbox.add(OutboxEvent.of(AUDIT, "audit-recorded", actor.userId(), payload)
                .withTenant(new TenantId(change.tenantId()))
                .withOccurredAt(change.at().toInstant()));
    }

    private static String time(OffsetDateTime value) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value.withOffsetSameInstant(ZoneOffset.ofHours(9)));
    }
}
