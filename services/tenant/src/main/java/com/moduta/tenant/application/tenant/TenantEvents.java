package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** F-TNT-01 지자체 등록, F-TNT-07 지자체 정보 수정, F-TNT-15 지자체 기본 정보 목록 조회 E3 */
@Component
@RequiredArgsConstructor
class TenantEvents {
    private final Outbox outbox;

    record Created(
            String tenantId,
            String tenantName,
            long infoChangeNo,
            String operationStatus,
            Map<String, Boolean> flags,
            long appliedNo,
            long latestChangeNo,
            Instant appliedAt) {}

    record Deployment(String tenantId, String jobId, String jobType) {}

    record Edit(String tenantId, String tenantName, long infoChangeNo, List<String> changedFields) {}

    record Warning(
            String alertType,
            String target,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, Object> params) {}

    void register(String id, String name, String job, Instant now) {
        var flags = GetTenantStatus.appliedFlags("REGISTERED", false);
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-TNT-01", 1, Created.class),
                        "created",
                        id,
                        new Created(id, name, 1, "REGISTERED", flags, 1, 1, now))
                .withTenant(new TenantId(id))
                .withOccurredAt(now));
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-TNT-06", 1, Deployment.class),
                        "deployment-requested",
                        id,
                        new Deployment(id, job, "DEPLOY"))
                .withTenant(new TenantId(id))
                .withOccurredAt(now));
        if (id.equals("899"))
            outbox.add(OutboxEvent.of(
                            new EventType<>("EV-COM-01", 1, Warning.class),
                            "ops-alert-requested",
                            "number-shortage",
                            new Warning(
                                    "TNT_NUMBER_SHORTAGE",
                                    "ROOT",
                                    koreanTime(now),
                                    koreanTime(now.plusSeconds(86400)),
                                    "URGENT",
                                    "number-shortage",
                                    id,
                                    Map.of("issuedTenantId", id, "remainingCount", 100)))
                    .withTenant(new TenantId(id))
                    .withOccurredAt(now));
    }

    void edit(Edit event) {
        outbox.add(OutboxEvent.of(new EventType<>("EV-TNT-03", 1, Edit.class), "info-changed", event.tenantId(), event)
                .withTenant(new TenantId(event.tenantId())));
    }

    private static OffsetDateTime koreanTime(Instant instant) {
        return instant.atZone(ZoneId.of("Asia/Seoul")).toOffsetDateTime();
    }

    void nameConflictAlert(String id, long infoChangeNo, Instant now, Duration validity) {
        String causeId = id + ":" + infoChangeNo;
        var warning = new Warning(
                "TNT_NAME_CONFLICT_REPEATED",
                "ROOT",
                koreanTime(now),
                koreanTime(now.plus(validity)),
                "URGENT",
                causeId,
                id,
                Map.of("tenantId", id, "infoChangeNo", infoChangeNo));
        outbox.add(
                OutboxEvent.of(new EventType<>("EV-COM-01", 1, Warning.class), "ops-alert-requested", causeId, warning)
                        .withTenant(new TenantId(id))
                        .withOccurredAt(now));
    }
}
