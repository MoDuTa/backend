package com.moduta.billing.domain.copy;

import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.common.tenant.TenantStatusCopy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체 상태와 이름의 사본(ERD 3.19). 상태와 이름은 따로 온다. */
@Repository
@RequiredArgsConstructor
public class TenantSnapshotRepository {

    private final JdbcClient jdbc;

    /** 한 지자체의 사본을 바꾸는 쪽끼리 차례를 세우고 읽는다. 상태를 받은 적이 없으면(이름만 있는 행 포함) 빈 사본이다. */
    public TenantStatusCopy<Boolean> lockStatus(String tenantId) {
        jdbc.sql("INSERT INTO tenant_snapshot (tenant_id) VALUES (?) ON CONFLICT (tenant_id) DO NOTHING")
                .param(tenantId)
                .update();
        return jdbc.sql("SELECT * FROM tenant_snapshot WHERE tenant_id = ? FOR UPDATE")
                .param(tenantId)
                .query((rs, row) -> status(rs))
                .single();
    }

    /** 판정에 쓸 사본. 잠그지 않으므로 바꾸는 쪽은 {@link #lockStatus}를 쓴다. */
    public Optional<TenantSnapshot> find(String tenantId) {
        return findAll(Set.of(tenantId)).stream().findFirst();
    }

    /** 커밋할 때까지 다른 쪽이 바꾸지 못하게 잡고 읽는다. 읽는 쪽끼리는 기다리지 않는다. */
    public Optional<TenantSnapshot> findForShare(String tenantId) {
        return jdbc.sql("SELECT * FROM tenant_snapshot WHERE tenant_id = ? FOR SHARE")
                .param(tenantId)
                .query((rs, row) -> snapshot(rs))
                .optional();
    }

    public List<TenantSnapshot> findAll(Collection<String> tenantIds) {
        return jdbc.sql("SELECT * FROM tenant_snapshot WHERE tenant_id = ANY(:tenantIds)")
                .param("tenantIds", tenantIds.toArray(String[]::new))
                .query((rs, row) -> snapshot(rs))
                .list();
    }

    public void saveStatus(String tenantId, TenantStatusCopy<Boolean> copy) {
        AppliedTenantStatus<Boolean> current = copy.current();
        if (current == null) {
            throw new IllegalArgumentException("현재 상태가 없는 지자체 사본은 저장하지 않습니다: " + tenantId);
        }
        @Nullable TenantReservation<Boolean> reservation = copy.reservation();
        jdbc.sql("""
                UPDATE tenant_snapshot
                SET current_status = :status, is_purchase_allowed = :isPurchaseAllowed, applied_no = :appliedNo,
                    applied_at = :appliedAt, latest_change_no = :latestChangeNo, reservation_no = :reservationNo,
                    scheduled_status = :scheduledStatus,
                    is_scheduled_purchase_allowed = :isScheduledPurchaseAllowed, scheduled_at = :scheduledAt
                WHERE tenant_id = :tenantId
                """)
                .param("tenantId", tenantId)
                .param("status", current.status().name())
                .param("isPurchaseAllowed", current.flags())
                .param("appliedNo", current.appliedNo())
                .param("appliedAt", timestamp(current.appliedAt()))
                .param("latestChangeNo", copy.latestChangeNo())
                .param("reservationNo", reservation == null ? null : reservation.reservationNo())
                .param(
                        "scheduledStatus",
                        reservation == null ? null : reservation.targetStatus().name())
                .param("isScheduledPurchaseAllowed", reservation == null ? null : reservation.flags())
                .param("scheduledAt", reservation == null ? null : timestamp(reservation.effectiveAt()))
                .update();
    }

    /** 정보 변경 번호가 사본보다 클 때만 이름을 바꾼다. 상태보다 먼저 온 이름은 상태가 빈 행으로 둔다. */
    public int saveNameIfNewer(TenantName name) {
        return jdbc.sql("""
                INSERT INTO tenant_snapshot AS saved (tenant_id, tenant_name, info_change_no)
                VALUES (:tenantId, :name, :infoChangeNo)
                ON CONFLICT (tenant_id) DO UPDATE
                SET tenant_name = EXCLUDED.tenant_name, info_change_no = EXCLUDED.info_change_no
                WHERE saved.info_change_no IS NULL OR saved.info_change_no < EXCLUDED.info_change_no
                """)
                .param("tenantId", name.tenantId())
                .param("name", name.name())
                .param("infoChangeNo", name.infoChangeNo())
                .update();
    }

    private static TenantSnapshot snapshot(ResultSet rs) throws SQLException {
        return new TenantSnapshot(rs.getString("tenant_id"), rs.getString("tenant_name"), status(rs));
    }

    private static TenantStatusCopy<Boolean> status(ResultSet rs) throws SQLException {
        return new TenantStatusCopy<>(rs.getLong("latest_change_no"), applied(rs), reservation(rs));
    }

    private static @Nullable AppliedTenantStatus<Boolean> applied(ResultSet rs) throws SQLException {
        long appliedNo = rs.getLong("applied_no");
        if (rs.wasNull()) {
            return null;
        }
        return new AppliedTenantStatus<>(
                appliedNo,
                TenantStatus.valueOf(rs.getString("current_status")),
                instant(rs, "applied_at"),
                rs.getBoolean("is_purchase_allowed"));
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
                rs.getBoolean("is_scheduled_purchase_allowed"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    private static OffsetDateTime timestamp(Instant time) {
        return time.atOffset(ZoneOffset.UTC);
    }
}
