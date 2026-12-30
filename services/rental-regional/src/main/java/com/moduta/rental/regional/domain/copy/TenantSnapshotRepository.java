package com.moduta.rental.regional.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusCopy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체 상태 사본(ERD 3.30). 한 행이다. */
@Repository
@RequiredArgsConstructor
public class TenantSnapshotRepository {

    private final JdbcClient jdbc;

    /** 사본을 바꾸는 쪽끼리 차례를 세운다. 아직 행이 없을 때도 막아야 해서 행이 아니라 테이블을 잠근다. 읽는 쪽은 막지 않는다. */
    public void lock() {
        jdbc.sql("LOCK TABLE tenant_snapshot IN SHARE ROW EXCLUSIVE MODE").update();
    }

    public Optional<TenantSnapshot> find() {
        return jdbc.sql("SELECT * FROM tenant_snapshot WHERE singleton_id = 1")
                .query((rs, row) -> new TenantSnapshot(
                        new TenantStatusCopy<>(rs.getLong("latest_change_no"), applied(rs), reservation(rs)),
                        rs.getObject("schedule_asked_at") != null))
                .optional();
    }

    /** 예정이 바뀌면 새 예정을 다시 물을 수 있게 물은 시각을 비운다. */
    public void save(TenantStatusCopy<Boolean> copy) {
        AppliedTenantStatus<Boolean> current = copy.current();
        if (current == null) {
            throw new IllegalArgumentException("현재 상태가 없는 지자체 사본은 저장하지 않습니다");
        }
        @Nullable TenantReservation<Boolean> reservation = copy.reservation();
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no,
                     reservation_no, scheduled_status, is_scheduled_rental_allowed, scheduled_at)
                VALUES (:status, :isRentalAllowed, :appliedNo, :appliedAt, :latestChangeNo,
                        :reservationNo, :scheduledStatus, :isScheduledRentalAllowed, :scheduledAt)
                ON CONFLICT (singleton_id) DO UPDATE
                SET current_status = EXCLUDED.current_status, is_rental_allowed = EXCLUDED.is_rental_allowed,
                    applied_no = EXCLUDED.applied_no, applied_at = EXCLUDED.applied_at,
                    latest_change_no = EXCLUDED.latest_change_no, reservation_no = EXCLUDED.reservation_no,
                    scheduled_status = EXCLUDED.scheduled_status,
                    is_scheduled_rental_allowed = EXCLUDED.is_scheduled_rental_allowed,
                    scheduled_at = EXCLUDED.scheduled_at,
                    schedule_asked_at = CASE WHEN tenant_snapshot.reservation_no = EXCLUDED.reservation_no
                                             THEN tenant_snapshot.schedule_asked_at END
                """)
                .param("status", current.status().name())
                .param("isRentalAllowed", current.flags())
                .param("appliedNo", current.appliedNo())
                .param("appliedAt", timestamp(current.appliedAt()))
                .param("latestChangeNo", copy.latestChangeNo())
                .param("reservationNo", reservation == null ? null : reservation.reservationNo())
                .param(
                        "scheduledStatus",
                        reservation == null ? null : reservation.targetStatus().name())
                .param("isScheduledRentalAllowed", reservation == null ? null : reservation.flags())
                .param("scheduledAt", reservation == null ? null : timestamp(reservation.effectiveAt()))
                .update();
    }

    /** 정리 완료 시각은 운영 종료한 지자체에만 있다. */
    public void saveCleanupIfEnded(OffsetDateTime cleanupCompletedAt) {
        jdbc.sql("""
                UPDATE tenant_snapshot SET cleanup_completed_at = :cleanupCompletedAt
                WHERE singleton_id = 1 AND current_status = 'ENDED'
                  AND cleanup_completed_at IS DISTINCT FROM :cleanupCompletedAt
                """).param("cleanupCompletedAt", cleanupCompletedAt).update();
    }

    /** 정리 완료 시각. 아직 받지 않았으면 비어 있다. */
    public Optional<OffsetDateTime> findCleanupCompletedAt() {
        return jdbc.sql("""
                SELECT cleanup_completed_at FROM tenant_snapshot
                WHERE singleton_id = 1 AND cleanup_completed_at IS NOT NULL
                """).query(OffsetDateTime.class).optional();
    }

    /** 운영 중지·종료의 알림을 맡는다. 0이면 중지·종료가 아니거나 그 적용을 이미 알렸다. */
    public int markNotifiedIfStopped() {
        return jdbc.sql("""
                UPDATE tenant_snapshot SET notified_applied_no = applied_no
                WHERE singleton_id = 1 AND current_status IN ('PAUSED', 'ENDED')
                  AND notified_applied_no IS DISTINCT FROM applied_no
                """).update();
    }

    /** 그 예정을 tenant에 물었다고 남긴다. 그사이 예정이 바뀌었으면 0이다. */
    public int markScheduleAskedIfSame(long reservationNo, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE tenant_snapshot SET schedule_asked_at = :now
                WHERE singleton_id = 1 AND reservation_no = :reservationNo AND schedule_asked_at IS NULL
                """)
                .param("now", now)
                .param("reservationNo", reservationNo)
                .update();
    }

    private static AppliedTenantStatus<Boolean> applied(ResultSet rs) throws SQLException {
        return new AppliedTenantStatus<>(
                rs.getLong("applied_no"),
                TenantStatus.valueOf(rs.getString("current_status")),
                instant(rs, "applied_at"),
                rs.getBoolean("is_rental_allowed"));
    }

    private static @Nullable TenantReservation<Boolean> reservation(ResultSet rs) throws SQLException {
        long reservationNo = rs.getLong("reservation_no");
        if (rs.wasNull()) {
            return null;
        }
        return new TenantReservation<>(
                reservationNo,
                TenantStatus.valueOf(rs.getString("scheduled_status")),
                instant(rs, "scheduled_at"),
                rs.getBoolean("is_scheduled_rental_allowed"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime timestamp(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
