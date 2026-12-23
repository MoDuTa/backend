package com.moduta.bike.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusCopy;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-BIK-01·10 관할 상태와 확정 종료 기록을 같은 잠금으로 대조한다. */
@Repository
@RequiredArgsConstructor
public class TenantBikeRepository {
    public record State(TenantStatusCopy<Boolean> copy, boolean recheck) {
        public static State empty() {
            return new State(TenantStatusCopy.empty(), true);
        }
    }

    private final JdbcClient jdbc;

    public void lockForRegistration() {
        jdbc.sql("LOCK TABLE registration_block IN SHARE MODE").update();
    }

    public void lockForUpdate() {
        jdbc.sql("LOCK TABLE registration_block IN SHARE ROW EXCLUSIVE MODE").update();
    }

    public boolean blocked() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM registration_block WHERE singleton_id=1)")
                .query(Boolean.class)
                .single();
    }

    public Optional<State> state() {
        return jdbc.sql("""
                SELECT current_status, is_registration_allowed, applied_no, applied_at, latest_change_no,
                       reservation_no, scheduled_status, is_scheduled_registration_allowed, scheduled_at, is_recheck_needed
                  FROM tenant_snapshot WHERE singleton_id=1
                """)
                .query((rs, row) -> {
                    String status = rs.getString("current_status");
                    AppliedTenantStatus<Boolean> current = status == null
                            ? null
                            : new AppliedTenantStatus<>(
                                    rs.getLong("applied_no"),
                                    TenantStatus.valueOf(status),
                                    rs.getObject("applied_at", OffsetDateTime.class)
                                            .toInstant(),
                                    rs.getBoolean("is_registration_allowed"));
                    Long reservationNo = rs.getObject("reservation_no", Long.class);
                    TenantReservation<Boolean> reservation = reservationNo == null
                            ? null
                            : new TenantReservation<>(
                                    reservationNo,
                                    TenantStatus.valueOf(rs.getString("scheduled_status")),
                                    rs.getObject("scheduled_at", OffsetDateTime.class)
                                            .toInstant(),
                                    rs.getBoolean("is_scheduled_registration_allowed"));
                    return new State(
                            new TenantStatusCopy<>(rs.getLong("latest_change_no"), current, reservation),
                            rs.getBoolean("is_recheck_needed"));
                })
                .optional();
    }

    public void save(State state) {
        var copy = state.copy();
        var current = copy.current();
        var reservation = copy.reservation();
        jdbc.sql("""
                INSERT INTO tenant_snapshot(singleton_id,current_status,is_registration_allowed,applied_no,applied_at,
                    latest_change_no,reservation_no,scheduled_status,is_scheduled_registration_allowed,scheduled_at,is_recheck_needed)
                VALUES (1,:state,:allowed,:applied,:appliedAt,:latest,:reservation,:scheduled,:scheduledAllowed,:scheduledAt,:recheck)
                ON CONFLICT(singleton_id) DO UPDATE SET
                    current_status=EXCLUDED.current_status,is_registration_allowed=EXCLUDED.is_registration_allowed,
                    applied_no=EXCLUDED.applied_no,applied_at=EXCLUDED.applied_at,latest_change_no=EXCLUDED.latest_change_no,
                    reservation_no=EXCLUDED.reservation_no,scheduled_status=EXCLUDED.scheduled_status,
                    is_scheduled_registration_allowed=EXCLUDED.is_scheduled_registration_allowed,
                    scheduled_at=EXCLUDED.scheduled_at,is_recheck_needed=EXCLUDED.is_recheck_needed
                """)
                .param("state", current == null ? null : current.status().name())
                .param("allowed", current == null ? null : current.flags())
                .param("applied", current == null ? null : current.appliedNo())
                .param("appliedAt", current == null ? null : timestamp(current.appliedAt()))
                .param("latest", copy.latestChangeNo())
                .param("reservation", reservation == null ? null : reservation.reservationNo())
                .param(
                        "scheduled",
                        reservation == null ? null : reservation.targetStatus().name())
                .param("scheduledAllowed", reservation == null ? null : reservation.flags())
                .param("scheduledAt", reservation == null ? null : timestamp(reservation.effectiveAt()))
                .param("recheck", state.recheck())
                .update();
    }

    public void blockAndCloseWaitingRepairs(long appliedNo, Instant endedAt, Instant now) {
        int added = jdbc.sql("""
                INSERT INTO registration_block(singleton_id,end_applied_no,ended_at,blocked_at)
                VALUES(1,:applied,:ended,:now) ON CONFLICT(singleton_id) DO NOTHING
                """)
                .param("applied", appliedNo)
                .param("ended", timestamp(endedAt))
                .param("now", timestamp(now))
                .update();
        if (added == 1) {
            jdbc.sql("""
                    UPDATE repair_task SET evidence_closed_at = :now, handover_ref = intake_id
                     WHERE task_status = 'READY' AND evidence_closed_at IS NULL
                    """).param("now", timestamp(now)).update();
        }
    }

    private static OffsetDateTime timestamp(Instant time) {
        return OffsetDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
