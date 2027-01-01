package com.moduta.prediction.domain.copy;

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

/** 지자체 상태 사본(ERD 3.2). 한 행이다. */
@Repository
@RequiredArgsConstructor
public class TenantSnapshotRepository {

    private final JdbcClient jdbc;

    /** 사본을 바꾸는 쪽끼리 차례를 세운다. 아직 행이 없을 때도 막아야 해서 행이 아니라 테이블을 잠근다. 읽는 쪽은 막지 않는다. */
    public void lock() {
        jdbc.sql("LOCK TABLE tenant_snapshot IN SHARE ROW EXCLUSIVE MODE").update();
    }

    public boolean exists() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM tenant_snapshot)")
                .query(Boolean.class)
                .single();
    }

    public Optional<TenantStatusCopy<Boolean>> find() {
        return jdbc.sql("SELECT * FROM tenant_snapshot WHERE singleton_id = 1")
                .query((rs, row) ->
                        new TenantStatusCopy<>(rs.getLong("latest_change_no"), applied(rs), reservation(rs)))
                .optional();
    }

    public void save(TenantStatusCopy<Boolean> copy) {
        @Nullable AppliedTenantStatus<Boolean> current = copy.current();
        if (current == null) {
            throw new IllegalArgumentException("현재 상태가 없는 지자체 사본은 저장하지 않습니다");
        }
        @Nullable TenantReservation<Boolean> reservation = copy.reservation();
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_refresh_target, applied_no, applied_at, latest_change_no,
                     reservation_no, scheduled_status, scheduled_at)
                VALUES (:status, :isRefreshTarget, :appliedNo, :appliedAt, :latestChangeNo,
                        :reservationNo, :scheduledStatus, :scheduledAt)
                ON CONFLICT (singleton_id) DO UPDATE
                SET current_status = EXCLUDED.current_status, is_refresh_target = EXCLUDED.is_refresh_target,
                    applied_no = EXCLUDED.applied_no, applied_at = EXCLUDED.applied_at,
                    latest_change_no = EXCLUDED.latest_change_no, reservation_no = EXCLUDED.reservation_no,
                    scheduled_status = EXCLUDED.scheduled_status, scheduled_at = EXCLUDED.scheduled_at
                """)
                .param("status", current.status().name())
                .param("isRefreshTarget", current.flags())
                .param("appliedNo", current.appliedNo())
                .param("appliedAt", timestamp(current.appliedAt()))
                .param("latestChangeNo", copy.latestChangeNo())
                .param("reservationNo", reservation == null ? null : reservation.reservationNo())
                .param(
                        "scheduledStatus",
                        reservation == null ? null : reservation.targetStatus().name())
                .param("scheduledAt", reservation == null ? null : timestamp(reservation.effectiveAt()))
                .update();
    }

    private static AppliedTenantStatus<Boolean> applied(ResultSet rs) throws SQLException {
        return new AppliedTenantStatus<>(
                rs.getLong("applied_no"),
                TenantStatus.valueOf(rs.getString("current_status")),
                instant(rs, "applied_at"),
                rs.getBoolean("is_refresh_target"));
    }

    private static @Nullable TenantReservation<Boolean> reservation(ResultSet rs) throws SQLException {
        long reservationNo = rs.getLong("reservation_no");
        if (rs.wasNull()) {
            return null;
        }
        TenantStatus status = TenantStatus.valueOf(rs.getString("scheduled_status"));
        return new TenantReservation<>(
                reservationNo, status, instant(rs, "scheduled_at"), TenantStatusUpdate.isRefreshTarget(status));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime timestamp(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }

    /** 예측 갱신을 하는 상태인지(R-PRD-01). 상태를 아직 모르면 거짓이다. */
    public boolean isRefreshTarget() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM tenant_snapshot WHERE is_refresh_target)")
                .query(Boolean.class)
                .single();
    }
}
