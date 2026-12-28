package com.moduta.report.infra.event.publish;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.NoticeChannel;
import com.moduta.report.domain.report.RealertScope;
import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** F-RPT-01·03·07·09 EV-RPT-01~04 알림 요청 아웃박스 발행기. */
@Component
@RequiredArgsConstructor
class ReportEventPublisher implements ReportEventPort {

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final Duration ALERT_VALID_DURATION = Duration.ofHours(24);
    private static final EventType<JsonNode> EV_RPT_01 = new EventType<>("EV-RPT-01", 1, JsonNode.class);
    private static final EventType<JsonNode> EV_RPT_02 = new EventType<>("EV-RPT-02", 1, JsonNode.class);
    private static final EventType<JsonNode> EV_RPT_03 = new EventType<>("EV-RPT-03", 1, JsonNode.class);
    private static final EventType<JsonNode> EV_RPT_04 = new EventType<>("EV-RPT-04", 1, JsonNode.class);

    private final Outbox outbox;
    private final DeploymentNames names;
    private final Clock clock;
    private final JsonMapper json;

    @Override
    public UUID publishNewReportAlert(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            boolean ridingAtReport,
            boolean lossInUse,
            boolean tenantEnded,
            Instant receivedAt) {
        String tenantId = names.tenantId().orElseThrow().value();
        Instant now = clock.instant();
        ObjectNode payload = json.createObjectNode()
                .put("alertType", "RPT_NEW_REPORT")
                .put("priority", "NORMAL")
                .put("targetTenantId", tenantId)
                .put("businessId", reportId)
                .put("causeId", reportId)
                .put("occurredAt", formatKst(receivedAt))
                .put("validUntil", formatKst(now.plus(ALERT_VALID_DURATION)));

        ArrayNode targetRoles = payload.putArray("targetRoles");
        if (tenantEnded) {
            targetRoles.add("CENTRAL_MASTER");
        } else {
            targetRoles.add("TENANT_MASTER").add("TENANT_GENERAL");
        }

        ObjectNode params = payload.putObject("params")
                .put("reportType", reportType.name())
                .put("isRidingAtReport", ridingAtReport)
                .put("isLossInUse", lossInUse);
        if (subType != null) {
            params.put("subType", subType.name());
        } else {
            params.putNull("subType");
        }

        return outbox.add(OutboxEvent.of(EV_RPT_01, "new-report-alert-requested", reportId, payload)
                .withOccurredAt(receivedAt));
    }

    @Override
    public UUID publishReplyAlert(
            String reportId,
            String reporterId,
            ReportType reportType,
            int replySeq,
            ReplyChangeKind changeKind,
            Instant repliedAt) {
        String tenantId = names.tenantId().orElseThrow().value();
        Instant now = clock.instant();
        ObjectNode payload = json.createObjectNode()
                .put("alertType", "RPT_REPLY")
                .put("priority", "NORMAL")
                .put("targetTenantId", tenantId)
                .put("targetUserId", reporterId)
                .put("businessId", reportId)
                .put("causeId", reportId + ":" + replySeq)
                .put("occurredAt", formatKst(repliedAt))
                .put("validUntil", formatKst(now.plus(ALERT_VALID_DURATION)));

        payload.putObject("params")
                .put("changeKind", changeKind.name())
                .put("replySeq", replySeq)
                .put("reportType", reportType.name());

        return outbox.add(OutboxEvent.of(EV_RPT_02, "reply-alert-requested", reporterId, payload)
                .withOccurredAt(repliedAt));
    }

    @Override
    public UUID publishTheftHoldRealert(
            String reportId, RealertScope realertScope, Instant receivedAt, Instant requestedAt) {
        String tenantId = names.tenantId().orElseThrow().value();
        ObjectNode payload = json.createObjectNode()
                .put("alertType", "RPT_THEFT_HOLD_REALERT")
                .put("priority", "NORMAL")
                .put("targetTenantId", tenantId)
                .put("businessId", reportId)
                .put("causeId", reportId)
                .put("occurredAt", formatKst(requestedAt))
                .put("validUntil", formatKst(requestedAt.plus(ALERT_VALID_DURATION)));

        ArrayNode targetRoles = payload.putArray("targetRoles");
        if (realertScope == RealertScope.CENTRAL_ONLY) {
            targetRoles.add("CENTRAL_MASTER");
        } else {
            targetRoles.add("TENANT_MASTER").add("TENANT_GENERAL").add("CENTRAL_MASTER");
        }

        payload.putObject("params").put("realertScope", realertScope.name()).put("receivedAt", formatKst(receivedAt));

        return outbox.add(OutboxEvent.of(EV_RPT_03, "theft-hold-realert-requested", reportId, payload)
                .withOccurredAt(requestedAt));
    }

    @Override
    public UUID publishCloseNotice(
            String reportId,
            String reporterId,
            ReportType reportType,
            String bikeNo,
            CloseReason closeReason,
            NoticeChannel channel,
            Instant closedAt) {
        String tenantId = names.tenantId().orElseThrow().value();
        Instant now = clock.instant();
        ObjectNode payload = json.createObjectNode()
                .put("alertType", "RPT_REPORT_CLOSED")
                .put("priority", "NORMAL")
                .put("targetTenantId", tenantId)
                .put("targetUserId", reporterId)
                .put("businessId", reportId)
                .put("causeId", reportId)
                .put("occurredAt", formatKst(closedAt))
                .put("validUntil", formatKst(now.plus(ALERT_VALID_DURATION)));

        payload.putObject("params")
                .put("closeReason", closeReason.name())
                .put("channel", channel.name())
                .put("reportType", reportType.name())
                .put("bikeNo", bikeNo);

        return outbox.add(OutboxEvent.of(EV_RPT_04, "close-notice-requested", reporterId, payload)
                .withOccurredAt(closedAt));
    }

    private static String formatKst(Instant instant) {
        return instant.atOffset(KST).toString();
    }
}
