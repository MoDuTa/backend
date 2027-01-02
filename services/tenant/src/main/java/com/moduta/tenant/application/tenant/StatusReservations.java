package com.moduta.tenant.application.tenant;

import static com.moduta.tenant.domain.TenantError.*;

import com.moduta.common.core.user.UserRole;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.tenant.application.tenant.TenantTransitions.*;
import java.sql.Timestamp;
import java.time.*;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-05 운영 중지 예정 관리, F-TNT-06 운영 종료 예정 관리. 지자체를 잠근 뒤 유효한 예약 한 건만 바꾼다. */
@Component
@RequiredArgsConstructor
public class StatusReservations {
    private final TenantTransitions transitions;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final JsonMapper json;
    static final ZoneOffset KST = ZoneOffset.ofHours(9);

    @Value("${moduta.tenant.reservation-minimum-delay}")
    private Duration minimumDelay;

    public enum Action {
        SCHEDULE,
        REPLACE,
        CANCEL
    }

    public record Form(
            @Nullable Long expectedVersion,
            @Nullable String reason,
            @Nullable OffsetDateTime effectiveAt,
            @Nullable String documentNo,
            @Nullable LocalDate receivedOn,
            @Nullable String confirmText) {}

    public record Command(
            String tenantId,
            String actor,
            UserRole role,
            @Nullable String scope,
            Action action,
            @Nullable Long reservationNo,
            Form form) {
        void validate(boolean ending) {
            TenantRegistration.id(tenantId);
            if (role == UserRole.TENANT_MASTER && !ending) {
                if (!tenantId.equals(scope)) throw TNT_TENANT_SCOPE_DENIED.failure();
                if (form.documentNo != null || form.receivedOn != null) throw TNT_INVALID_INPUT.failure();
            } else if (role == UserRole.CENTRAL_MASTER) {
                if (form.documentNo == null || form.documentNo.isBlank() || form.receivedOn == null)
                    throw TNT_DOCUMENT_REQUIRED.failure();
                if (ending && !tenantId.equals(form.confirmText)) throw TNT_CONFIRM_TEXT_MISMATCH.failure();
            } else throw TNT_FORBIDDEN.failure();
            if (form.expectedVersion == null
                    || form.expectedVersion < 1
                    || form.reason == null
                    || form.reason.isBlank()
                    || (action == Action.SCHEDULE) != (reservationNo == null)
                    || (reservationNo != null && reservationNo < 1)
                    || (action == Action.CANCEL && form.effectiveAt != null)) throw TNT_INVALID_INPUT.failure();
        }
    }

    public record Detail(
            long reservationNo,
            String targetStatus,
            OffsetDateTime effectiveAt,
            Map<String, Boolean> flags,
            String status,
            @Nullable Long previousReservationNo,
            String reason,
            String requestedBy,
            @Nullable Long closedChangeNo) {}

    public record Result(
            String tenantId,
            String operationStatus,
            long version,
            long appliedNo,
            long latestChangeNo,
            Detail reservation,
            @Nullable Long closedReservationNo) {}

    public static final class TooEarly extends RuntimeException {
        private static final long serialVersionUID = 1L;
        public final OffsetDateTime earliest;

        TooEarly(Instant earliest) {
            this.earliest = earliest.atOffset(KST);
        }
    }

    record Pending(
            long number,
            String target,
            Instant effective,
            @Nullable Long previous,
            String reason,
            String actor,
            String role) {}

    @Nullable
    Pending current(String id) {
        return jdbc.sql("""
            SELECT r.reservation_no,r.target_status,r.effective_at,r.previous_reservation_no,r.reason,r.requested_by,o.actor_role
            FROM status_reservation r JOIN operation_history o USING(tenant_id,reservation_no)
            WHERE r.tenant_id=? AND r.status='RESERVED' AND o.change_no=r.reservation_no
              AND o.operation_type IN ('SCHEDULE','REPLACE') FOR UPDATE OF r
            """)
                .param(id)
                .query((r, n) -> new Pending(
                        r.getLong(1),
                        r.getString(2),
                        r.getTimestamp(3).toInstant(),
                        r.getObject(4, Long.class),
                        r.getString(5),
                        r.getString(6),
                        r.getString(7)))
                .optional()
                .orElse(null);
    }

    record State(OffsetDateTime appliedAt, boolean prepared, boolean activated) {}

    State state(Area area) {
        return jdbc.sql("""
            SELECT applied_at,
              EXISTS(SELECT FROM status_history WHERE tenant_id=h.tenant_id AND operation_status='READY'),
              EXISTS(SELECT FROM status_history WHERE tenant_id=h.tenant_id AND operation_status='ACTIVE')
            FROM status_history h WHERE tenant_id=? AND applied_no=? AND operation_status=?
            """)
                .params(area.id(), area.applied(), area.status())
                .query((r, n) ->
                        new State(r.getTimestamp(1).toInstant().atOffset(KST), r.getBoolean(2), r.getBoolean(3)))
                .optional()
                .orElseThrow(TNT_SOURCE_UNAVAILABLE::failure);
    }

    Result change(Command c, String target) {
        c.validate(target.equals("ENDED"));
        Instant received = time.now();
        String id = c.tenantId;
        var area = transitions.area(id, true);
        if (!Objects.equals(area.version(), c.form.expectedVersion)) throw TNT_VERSION_CONFLICT.failure();
        if (area.status().equals("ENDED")
                || (target.equals("PAUSED") && !area.status().equals("ACTIVE"))) throw TNT_STATUS_NOT_ALLOWED.failure();
        var old = current(id);
        if (c.action == Action.SCHEDULE) {
            if (old != null) throw TNT_RESERVATION_CONFLICT.failure();
        } else {
            if (old == null || !old.target.equals(target) || !Objects.equals(old.number, c.reservationNo))
                throw TNT_RESERVATION_CONFLICT.failure();
            if (c.role == UserRole.TENANT_MASTER && !old.role.equals("TENANT_MASTER")) throw TNT_FORBIDDEN.failure();
            if (!time.now().isBefore(old.effective)) throw TNT_RESERVATION_ALREADY_DUE.failure();
        }
        long change = area.latest() + 1;
        var state = state(area);
        boolean cancel = c.action == Action.CANCEL;
        if (old != null) close(id, old, change, cancel);
        var pending = cancel ? Objects.requireNonNull(old) : create(c, target, change, received);
        long historyNo = cancel ? pending.number : change;
        jdbc.sql("""
            INSERT INTO operation_history(tenant_id,operation_type,actor_role,actor_id,reservation_no,change_no,reason,document_no,received_on,before_value,after_value)
            VALUES (?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb)
            """)
                .params(id, c.action.name(), c.role.name(), c.actor, historyNo, change)
                .param(c.form.reason)
                .param(c.form.documentNo)
                .param(c.form.receivedOn)
                .param(old == null ? null : summary(old))
                .param(cancel ? null : summary(pending))
                .update();
        jdbc.sql("UPDATE tenant SET latest_status_change_no=?,version=version+1 WHERE tenant_id=?")
                .params(change, id)
                .update();
        var flags = GetTenantStatus.appliedFlags(target, state.activated);
        var at = pending.effective.atOffset(KST);
        transitions.publish(
                new StatusChange(
                        id,
                        c.action.name(),
                        change,
                        area.applied(),
                        null,
                        area.status(),
                        GetTenantStatus.appliedFlags(area.status(), state.activated),
                        state.appliedAt,
                        null,
                        null,
                        cancel ? null : new Reservation(change, target, at, flags),
                        c.reservationNo),
                time.now());
        var detail = new Detail(
                pending.number,
                target,
                at,
                flags,
                cancel ? "CANCELLED" : "RESERVED",
                pending.previous,
                pending.reason,
                pending.actor,
                cancel ? change : null);
        return new Result(id, area.status(), area.version() + 1, area.applied(), change, detail, c.reservationNo);
    }

    private String summary(Pending reservation) {
        return json.writeValueAsString(
                Map.of("targetStatus", reservation.target, "effectiveAt", reservation.effective.atOffset(KST)));
    }

    private Pending create(Command c, String target, long change, Instant received) {
        Instant earliest = received.plus(minimumDelay);
        Instant at = c.form.effectiveAt == null ? earliest : c.form.effectiveAt.toInstant();
        if (at.isBefore(earliest)) throw new TooEarly(earliest);
        Instant stored = jdbc.sql("""
            INSERT INTO status_reservation(tenant_id,reservation_no,previous_reservation_no,target_status,status,effective_at,requested_by,reason)
            VALUES(?,?,?,?,'RESERVED',?,?,?) RETURNING effective_at
            """)
                .params(c.tenantId, change)
                .param(c.reservationNo)
                .params(target, Timestamp.from(at), c.actor)
                .param(c.form.reason)
                .query(Timestamp.class)
                .single()
                .toInstant();
        return new Pending(
                change, target, stored, c.reservationNo, Objects.requireNonNull(c.form.reason), c.actor, c.role.name());
    }

    private void close(String id, Pending old, long change, boolean cancel) {
        if (jdbc.sql("""
            UPDATE status_reservation SET status=?,closed_change_no=?
            WHERE tenant_id=? AND reservation_no=? AND status='RESERVED' AND effective_at>clock_timestamp()
            """)
                        .params(cancel ? "CANCELLED" : "REPLACED", change, id, old.number)
                        .update()
                != 1) throw TNT_RESERVATION_ALREADY_DUE.failure();
        // 아웃박스 저장까지 마치는 동안 기존 적용 시각을 넘겼으면 변경 전체를 되돌린다.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void beforeCommit(boolean readOnly) {
                if (!time.now().isBefore(old.effective)) throw TNT_RESERVATION_ALREADY_DUE.failure();
            }
        });
    }
}
