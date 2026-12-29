package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.*;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-TNT-11 준비 전환, F-TNT-04 활성화·재개 요청 처리. 잠근 원본과 적용 이력, 회신 대상을 함께 기록한다. */
@Component
@RequiredArgsConstructor
class TenantTransitions {
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final Outbox outbox;
    private final ApplicationEventPublisher changes;

    @Value("${moduta.tenant.delivery-retry-interval}")
    private Duration interval;

    record Area(
            String id,
            String name,
            String status,
            long version,
            long applied,
            long latest,
            String job,
            String deployment,
            String issuance) {
        String requestType() {
            return switch (status) {
                case "READY" -> "ACTIVATE";
                case "PAUSED" -> "RESUME";
                default -> throw TNT_STATUS_NOT_ALLOWED.failure();
            };
        }
    }

    Optional<Area> find(String id, boolean lock) {
        return jdbc.sql("SELECT * FROM tenant WHERE tenant_id=?" + (lock ? " FOR UPDATE" : ""))
                .param(id)
                .query((r, n) -> new Area(
                        id,
                        r.getString("tenant_name"),
                        r.getString("operation_status"),
                        r.getLong("version"),
                        r.getLong("applied_status_change_no"),
                        r.getLong("latest_status_change_no"),
                        r.getString("current_deployment_job_id"),
                        r.getString("deployment_status"),
                        r.getString("master_issuance_status")))
                .optional();
    }

    Area area(String id, boolean lock) {
        return find(id, lock).orElseThrow(TNT_TENANT_NOT_FOUND::failure);
    }

    record Reservation(
            long reservationNo, String targetStatus, OffsetDateTime effectiveAt, Map<String, Boolean> flags) {}

    record StatusChange(
            String tenantId,
            String changeType,
            long changeNo,
            long appliedNo,
            @Nullable Long previousAppliedNo,
            String operationStatus,
            Map<String, Boolean> flags,
            OffsetDateTime appliedAt,
            @Nullable String terminationType,
            @Nullable OffsetDateTime endedAt,
            @Nullable Reservation reservation,
            @Nullable Long closedReservationNo) {}

    StatusChange apply(
            Area area,
            @Nullable String request,
            @Nullable String actor,
            @Nullable String document,
            @Nullable LocalDate received) {
        boolean preparing = request == null;
        String status = preparing ? "READY" : "ACTIVE";
        long change = area.latest + 1;
        String id = area.id;
        Instant now = time.now();
        if (jdbc.sql("""
            UPDATE tenant SET operation_status=?,master_issuance_status='ISSUED',version=version+1,
              status_reason=NULL,status_actor_role=NULL,latest_status_change_no=?,applied_status_change_no=?
            WHERE tenant_id=? AND version=? AND operation_status=?
            """)
                        .params(status, change, change, id, area.version, area.status)
                        .update()
                != 1) throw TNT_STATUS_CHANGED.failure();
        long history = jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,request_id,change_no,document_no,received_on)
            VALUES(?,?,?,?,?,?,?,?) RETURNING history_id
            """)
                .params(id, preparing ? "PREPARE" : "ACCEPT", preparing ? "SYSTEM" : "CENTRAL_MASTER")
                .param(actor)
                .param(request)
                .param(change)
                .param(document)
                .param(received)
                .query(Long.class)
                .single();
        jdbc.sql("""
            INSERT INTO status_history(tenant_id,history_id,applied_no,previous_applied_no,operation_status,applied_at)
            VALUES(?,?,?,?,?,?)
            """)
                .params(id, history, change, area.applied, status, Timestamp.from(now))
                .update();
        var reservation = jdbc.sql("""
            SELECT reservation_no,target_status,effective_at FROM status_reservation WHERE tenant_id=? AND status='RESERVED'
            """)
                .param(id)
                .query((r, n) -> new Reservation(
                        r.getLong(1),
                        r.getString(2),
                        r.getTimestamp(3).toInstant().atOffset(ZoneOffset.ofHours(9)),
                        GetTenantStatus.appliedFlags(r.getString(2), !preparing)))
                .optional()
                .orElse(null);
        var applied = new StatusChange(
                id,
                "APPLY",
                change,
                change,
                area.applied,
                status,
                GetTenantStatus.appliedFlags(status, !preparing),
                now.atOffset(ZoneOffset.ofHours(9)),
                null,
                null,
                reservation,
                null);
        publish(applied, now);
        return applied;
    }

    void publish(StatusChange applied, Instant now) {
        String id = applied.tenantId();
        long change = applied.changeNo();
        var event = outbox.add(
                OutboxEvent.of(new EventType<>("EV-TNT-02", 1, StatusChange.class), "status-changed", id, applied)
                        .withTenant(new TenantId(id))
                        .withOccurredAt(now));
        jdbc.sql("""
            INSERT INTO status_delivery_ack(tenant_id,change_no,event_id,next_attempt_at)
            VALUES (?,?,?,?)
            """)
                .params(id, change, event, Timestamp.from(now.plus(interval)))
                .update();
        changes.publishEvent(new RefreshTenantStatus.Changed(id));
    }

    record Notice(
            String alertType,
            List<String> targetRoles,
            @Nullable String targetTenantId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String priority,
            String causeId,
            String businessId,
            Map<String, String> params) {}

    void notify(
            Area area,
            String type,
            @Nullable String request,
            @Nullable String requestType,
            @Nullable String rejection) {
        String id = area.id;
        boolean issuance = type.equals("TNT_MASTER_ISSUABLE");
        boolean central = issuance || type.equals("TNT_ACTIVATION_SUBMITTED");
        var params = new LinkedHashMap<String, String>();
        params.put("tenantId", id);
        params.put("tenantName", area.name);
        if (issuance) params.put("jobId", area.job);
        else params.put("requestType", Objects.requireNonNull(requestType));
        if (rejection != null) params.put("rejectReason", rejection);
        String cause = issuance ? id + ":" + area.job : request + ":" + type;
        var now = time.now().atOffset(ZoneOffset.ofHours(9));
        var notice = new Notice(
                type,
                List.of(central ? "CENTRAL_MASTER" : "TENANT_MASTER"),
                central ? null : id,
                now,
                now.plusHours(24),
                "NORMAL",
                cause,
                issuance ? id : Objects.requireNonNull(request),
                params);
        outbox.add(OutboxEvent.of(
                        new EventType<>(issuance ? "EV-TNT-05" : "EV-TNT-04", 1, Notice.class),
                        issuance ? "master-issuable" : "alert-requested",
                        cause,
                        notice)
                .withTenant(new TenantId(id))
                .withOccurredAt(now.toInstant()));
    }

    void warn(String id, String type, String cause, Map<String, Object> params) {
        var now = time.now().atOffset(ZoneOffset.ofHours(9));
        var warning = new TenantEvents.Warning(type, "ROOT", now, now.plusHours(24), "URGENT", cause, id, params);
        outbox.add(OutboxEvent.of(
                        new EventType<>("EV-COM-01", 1, TenantEvents.Warning.class),
                        "ops-alert-requested",
                        cause,
                        warning)
                .withTenant(new TenantId(id))
                .withOccurredAt(now.toInstant()));
    }
}
