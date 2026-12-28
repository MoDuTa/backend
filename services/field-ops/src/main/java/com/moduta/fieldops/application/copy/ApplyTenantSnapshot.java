package com.moduta.fieldops.application.copy;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusChange;
import java.sql.Types;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-FOP-11 지자체 상태 사본(tenant_snapshot)의 현재 상태와 예정을 반영한다. */
@Service
@RequiredArgsConstructor
public class ApplyTenantSnapshot {
    private final JdbcClient jdbc;
    private final DeploymentNames names;

    private record Stored(
            String currentStatus,
            long appliedNo,
            OffsetDateTime appliedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable String scheduledStatus,
            @Nullable OffsetDateTime scheduledAt) {}

    private record Reservation(long reservationNo, String targetStatus, OffsetDateTime effectiveAt) {}

    @Transactional
    public void execute(JsonNode data, boolean fromEvent) {
        String tenant = names.tenantId().orElseThrow().value();
        if (!tenant.equals(text(data, "tenantId"))) throw invalid();

        boolean applyCurrent = true;
        long incomingChangeNo;
        if (fromEvent) {
            var changeType = parseChangeType(text(data, "changeType"));
            applyCurrent = changeType == TenantStatusChange.Type.APPLY;
            incomingChangeNo = nonNegativeLong(data, "changeNo");
        } else {
            incomingChangeNo = nonNegativeLong(data, "latestChangeNo");
        }

        String status = parseStatus(text(data, "operationStatus"));
        long appliedNo = nonNegativeLong(data, "appliedNo");
        OffsetDateTime appliedAt = parseTime(text(data, "appliedAt"));
        if (incomingChangeNo < appliedNo) throw invalid();

        Reservation reservation = parseReservation(data.get("reservation"));
        String initialStatus = applyCurrent ? status : TenantStatus.REGISTERED.name();
        long initialAppliedNo = applyCurrent ? appliedNo : 0L;
        long initialLatestChangeNo = Math.max(incomingChangeNo, initialAppliedNo);

        var existing = lockExisting();
        if (existing == null) {
            int inserted = jdbc.sql("""
                    insert into tenant_snapshot(
                        singleton_id, current_status, applied_no, applied_at, latest_change_no,
                        reservation_no, scheduled_status, scheduled_at, history_checked_no)
                    values (1, :status, :appliedNo, :appliedAt, :latestChangeNo,
                        :resNo, :resStatus, :resAt, 0)
                    on conflict (singleton_id) do nothing
                    """)
                    .param("status", initialStatus)
                    .param("appliedNo", initialAppliedNo)
                    .param("appliedAt", appliedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                    .param("latestChangeNo", initialLatestChangeNo)
                    .param("resNo", reservation == null ? null : reservation.reservationNo(), Types.BIGINT)
                    .param("resStatus", reservation == null ? null : reservation.targetStatus(), Types.VARCHAR)
                    .param(
                            "resAt",
                            reservation == null ? null : reservation.effectiveAt(),
                            Types.TIMESTAMP_WITH_TIMEZONE)
                    .update();
            if (inserted == 1) return;
            existing = lockExisting();
            if (existing == null) throw new IllegalStateException("tenant_snapshot 행을 잠글 수 없습니다.");
        }

        boolean updateCurrent = applyCurrent && appliedNo > existing.appliedNo();
        boolean updateReservation = incomingChangeNo > existing.latestChangeNo();
        if (!updateCurrent && !updateReservation) return;

        String nextStatus = updateCurrent ? status : existing.currentStatus();
        long nextAppliedNo = updateCurrent ? appliedNo : existing.appliedNo();
        OffsetDateTime nextAppliedAt = updateCurrent ? appliedAt : existing.appliedAt();
        long nextLatestChangeNo = Math.max(existing.latestChangeNo(), Math.max(incomingChangeNo, nextAppliedNo));
        @Nullable
        Long nextResNo = updateReservation
                ? (reservation == null ? null : reservation.reservationNo())
                : existing.reservationNo();
        @Nullable
        String nextResStatus = updateReservation
                ? (reservation == null ? null : reservation.targetStatus())
                : existing.scheduledStatus();
        @Nullable
        OffsetDateTime nextResAt =
                updateReservation ? (reservation == null ? null : reservation.effectiveAt()) : existing.scheduledAt();

        jdbc.sql("""
                update tenant_snapshot
                   set current_status = :status,
                       applied_no = :appliedNo,
                       applied_at = :appliedAt,
                       latest_change_no = :latestChangeNo,
                       reservation_no = :resNo,
                       scheduled_status = :resStatus,
                       scheduled_at = :resAt
                 where singleton_id = 1
                """)
                .param("status", nextStatus)
                .param("appliedNo", nextAppliedNo)
                .param("appliedAt", nextAppliedAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .param("latestChangeNo", nextLatestChangeNo)
                .param("resNo", nextResNo, Types.BIGINT)
                .param("resStatus", nextResStatus, Types.VARCHAR)
                .param("resAt", nextResAt, Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    private @Nullable Stored lockExisting() {
        return jdbc.sql("""
                select current_status, applied_no, applied_at, latest_change_no,
                       reservation_no, scheduled_status, scheduled_at
                  from tenant_snapshot
                 where singleton_id = 1
                   for update
                """).query(Stored.class).optional().orElse(null);
    }

    private static @Nullable Reservation parseReservation(@Nullable JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) return null;
        if (!node.isObject()) throw invalid();
        long resNo = nonNegativeLong(node, "reservationNo");
        String targetStatus = parseStatus(text(node, "targetStatus"));
        OffsetDateTime effectiveAt = parseTime(text(node, "effectiveAt"));
        return new Reservation(resNo, targetStatus, effectiveAt);
    }

    private static TenantStatusChange.Type parseChangeType(String value) {
        try {
            return TenantStatusChange.Type.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static String parseStatus(String value) {
        try {
            return TenantStatus.valueOf(value).name();
        } catch (IllegalArgumentException e) {
            throw invalid();
        }
    }

    private static OffsetDateTime parseTime(String value) {
        try {
            Instant instant = OffsetDateTime.parse(value).toInstant();
            return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
        } catch (DateTimeException e) {
            throw invalid();
        }
    }

    private static String text(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isString() || value.asString().isBlank()) throw invalid();
        return value.asString();
    }

    private static long nonNegativeLong(JsonNode node, String field) {
        var value = node.path(field);
        if (!value.isIntegralNumber() || !value.canConvertToLong() || value.asLong() < 0) throw invalid();
        return value.asLong();
    }

    private static UnreadableEventException invalid() {
        return new UnreadableEventException("지자체 상태 사본 대상 또는 필수 항목 오류");
    }
}
