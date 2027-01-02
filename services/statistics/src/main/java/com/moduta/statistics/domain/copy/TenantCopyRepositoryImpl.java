package com.moduta.statistics.domain.copy;

import com.moduta.common.tenant.TenantStatus;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STT-01·03 PostgreSQL 기반 지자체 사본·적용 이력·활성 기간 저장소 구현. */
@Repository
@RequiredArgsConstructor
class TenantCopyRepositoryImpl implements TenantCopyRepository {

    private final JdbcClient jdbc;

    @Override
    public void ensureSnapshotExists(String tenantId) {
        jdbc.sql("""
                INSERT INTO tenant_snapshot (tenant_id)
                VALUES (:tenantId)
                ON CONFLICT (tenant_id) DO NOTHING
                """).param("tenantId", tenantId).update();
    }

    @Override
    public TenantSnapshotRow lockSnapshot(String tenantId) {
        return jdbc.sql("""
                SELECT tenant_id, tenant_name, info_change_no, current_status, applied_no, applied_at,
                       latest_change_no, reservation_no, scheduled_status, scheduled_at,
                       history_confirmed_no, is_listed, first_active_date
                  FROM tenant_snapshot
                 WHERE tenant_id = :tenantId
                   FOR UPDATE
                """)
                .param("tenantId", tenantId)
                .query(TenantCopyRepositoryImpl::mapSnapshot)
                .single();
    }

    @Override
    public Optional<TenantSnapshotRow> findSnapshot(String tenantId) {
        return jdbc.sql("""
                SELECT tenant_id, tenant_name, info_change_no, current_status, applied_no, applied_at,
                       latest_change_no, reservation_no, scheduled_status, scheduled_at,
                       history_confirmed_no, is_listed, first_active_date
                  FROM tenant_snapshot
                 WHERE tenant_id = :tenantId
                """)
                .param("tenantId", tenantId)
                .query(TenantCopyRepositoryImpl::mapSnapshot)
                .optional();
    }

    @Override
    public List<ListedTenantRow> findListedTenants() {
        return jdbc.sql("""
                SELECT tenant_id, tenant_name, current_status
                  FROM tenant_snapshot
                 WHERE is_listed = true
                 ORDER BY tenant_id ASC
                """)
                .query((rs, rowNum) -> new ListedTenantRow(
                        rs.getString("tenant_id"),
                        rs.getString("tenant_name"),
                        parseStatus(rs.getString("current_status"))))
                .list();
    }

    @Override
    public List<String> findAllSnapshotTenantIds() {
        return jdbc.sql("""
                SELECT tenant_id
                  FROM tenant_snapshot
                 ORDER BY tenant_id ASC
                """).query(String.class).list();
    }

    @Override
    public int updateNameIfNewer(String tenantId, String tenantName, long infoChangeNo) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET tenant_name = :tenantName,
                       info_change_no = :infoChangeNo
                 WHERE tenant_id = :tenantId
                   AND (info_change_no IS NULL OR info_change_no < :infoChangeNo)
                """)
                .param("tenantName", tenantName)
                .param("infoChangeNo", infoChangeNo)
                .param("tenantId", tenantId)
                .update();
    }

    @Override
    public int initializeStatusIfEmpty(
            String tenantId,
            TenantStatus status,
            long appliedNo,
            Instant appliedAt,
            long latestChangeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET current_status = :status,
                       applied_no = :appliedNo,
                       applied_at = :appliedAt,
                       latest_change_no = :latestChangeNo,
                       reservation_no = :reservationNo,
                       scheduled_status = :scheduledStatus,
                       scheduled_at = :scheduledAt,
                       is_listed = is_listed OR (:status = 'ACTIVE')
                 WHERE tenant_id = :tenantId
                   AND current_status IS NULL
                """)
                .param("status", status.name())
                .param("appliedNo", appliedNo)
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("latestChangeNo", latestChangeNo)
                .param("reservationNo", reservationNo, Types.BIGINT)
                .param("scheduledStatus", scheduledStatus == null ? null : scheduledStatus.name(), Types.VARCHAR)
                .param("scheduledAt", scheduledAt == null ? null : Timestamp.from(scheduledAt), Types.TIMESTAMP)
                .param("tenantId", tenantId)
                .update();
    }

    @Override
    public int updateReservationIfNewer(
            String tenantId,
            long changeNo,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Instant scheduledAt) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET latest_change_no = :changeNo,
                       reservation_no = :reservationNo,
                       scheduled_status = :scheduledStatus,
                       scheduled_at = :scheduledAt
                 WHERE tenant_id = :tenantId
                   AND current_status IS NOT NULL
                   AND latest_change_no < :changeNo
                """)
                .param("changeNo", changeNo)
                .param("reservationNo", reservationNo, Types.BIGINT)
                .param("scheduledStatus", scheduledStatus == null ? null : scheduledStatus.name(), Types.VARCHAR)
                .param("scheduledAt", scheduledAt == null ? null : Timestamp.from(scheduledAt), Types.TIMESTAMP)
                .param("tenantId", tenantId)
                .update();
    }

    @Override
    public int updateAppliedStatusIfNewer(String tenantId, TenantStatus status, long appliedNo, Instant appliedAt) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET current_status = CASE WHEN applied_no < :appliedNo THEN :status ELSE current_status END,
                       applied_no = CASE WHEN applied_no < :appliedNo THEN :appliedNo ELSE applied_no END,
                       applied_at = CASE WHEN applied_no < :appliedNo THEN :appliedAt ELSE applied_at END,
                       latest_change_no = CASE
                           WHEN applied_no < :appliedNo THEN GREATEST(latest_change_no, :appliedNo)
                           ELSE latest_change_no
                       END,
                       is_listed = is_listed OR (:status = 'ACTIVE')
                 WHERE tenant_id = :tenantId
                   AND current_status IS NOT NULL
                   AND (applied_no < :appliedNo OR (:status = 'ACTIVE' AND NOT is_listed))
                """)
                .param("status", status.name())
                .param("appliedNo", appliedNo)
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("tenantId", tenantId)
                .update();
    }

    @Override
    public int insertStatusHistoryIfAbsent(
            String tenantId,
            long appliedNo,
            @Nullable Long prevAppliedNo,
            TenantStatus status,
            Instant appliedAt,
            String historySource) {
        return jdbc.sql("""
                INSERT INTO tenant_status_history (
                    tenant_id, applied_no, prev_applied_no, status, applied_at, history_source
                )
                VALUES (:tenantId, :appliedNo, :prevAppliedNo, :status, :appliedAt, :historySource)
                ON CONFLICT DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("appliedNo", appliedNo)
                .param("prevAppliedNo", prevAppliedNo, Types.BIGINT)
                .param("status", status.name())
                .param("appliedAt", Timestamp.from(appliedAt))
                .param("historySource", historySource)
                .update();
    }

    @Override
    public List<StatusHistoryRow> findHistoriesAfter(String tenantId, long confirmedNo) {
        return jdbc.sql("""
                SELECT applied_no, prev_applied_no, status, applied_at
                  FROM tenant_status_history
                 WHERE tenant_id = :tenantId
                   AND applied_no > :confirmedNo
                 ORDER BY applied_no ASC
                """)
                .param("tenantId", tenantId)
                .param("confirmedNo", confirmedNo)
                .query((rs, rowNum) -> new StatusHistoryRow(
                        rs.getLong("applied_no"),
                        rs.getObject("prev_applied_no", Long.class),
                        TenantStatus.valueOf(rs.getString("status")),
                        rs.getTimestamp("applied_at").toInstant()))
                .list();
    }

    @Override
    public int advanceHistoryConfirmedIfMatches(
            String tenantId,
            long expectedConfirmedNo,
            long nextAppliedNo,
            boolean activate,
            @Nullable LocalDate activeDate) {
        return jdbc.sql("""
                UPDATE tenant_snapshot
                   SET history_confirmed_no = :nextAppliedNo,
                       is_listed = is_listed OR :activate,
                       first_active_date = CASE
                           WHEN :activate AND first_active_date IS NULL THEN :activeDate
                           ELSE first_active_date
                       END
                 WHERE tenant_id = :tenantId
                   AND history_confirmed_no = :expectedConfirmedNo
                   AND applied_no IS NOT NULL
                   AND :nextAppliedNo <= applied_no
                """)
                .param("nextAppliedNo", nextAppliedNo)
                .param("activate", activate)
                .param("activeDate", activeDate == null ? null : Date.valueOf(activeDate), Types.DATE)
                .param("tenantId", tenantId)
                .param("expectedConfirmedNo", expectedConfirmedNo)
                .update();
    }

    @Override
    public int openActivePeriodIfNoneOpen(String tenantId, LocalDate startDate, long openedAppliedNo) {
        return jdbc.sql("""
                INSERT INTO tenant_active_period (tenant_id, start_date, end_date, opened_applied_no, closed_applied_no)
                VALUES (:tenantId, :startDate, NULL, :openedAppliedNo, NULL)
                ON CONFLICT DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("startDate", Date.valueOf(startDate))
                .param("openedAppliedNo", openedAppliedNo)
                .update();
    }

    @Override
    public int closeOpenActivePeriod(String tenantId, LocalDate endDate, long closedAppliedNo) {
        return jdbc.sql("""
                UPDATE tenant_active_period
                   SET end_date = :endDate,
                       closed_applied_no = :closedAppliedNo
                 WHERE tenant_id = :tenantId
                   AND end_date IS NULL
                   AND closed_applied_no IS NULL
                   AND :closedAppliedNo > opened_applied_no
                   AND :endDate >= start_date
                """)
                .param("endDate", Date.valueOf(endDate))
                .param("closedAppliedNo", closedAppliedNo)
                .param("tenantId", tenantId)
                .update();
    }

    private static TenantSnapshotRow mapSnapshot(ResultSet rs, int rowNum) throws SQLException {
        Timestamp appliedAt = rs.getTimestamp("applied_at");
        Timestamp scheduledAt = rs.getTimestamp("scheduled_at");
        Date firstActive = rs.getDate("first_active_date");
        return new TenantSnapshotRow(
                rs.getString("tenant_id"),
                rs.getString("tenant_name"),
                rs.getObject("info_change_no", Long.class),
                parseStatus(rs.getString("current_status")),
                rs.getObject("applied_no", Long.class),
                appliedAt == null ? null : appliedAt.toInstant(),
                rs.getObject("latest_change_no", Long.class),
                rs.getObject("reservation_no", Long.class),
                parseStatus(rs.getString("scheduled_status")),
                scheduledAt == null ? null : scheduledAt.toInstant(),
                rs.getLong("history_confirmed_no"),
                rs.getBoolean("is_listed"),
                firstActive == null ? null : firstActive.toLocalDate());
    }

    private static @Nullable TenantStatus parseStatus(@Nullable String raw) {
        return raw == null ? null : TenantStatus.valueOf(raw);
    }
}
