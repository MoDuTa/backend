package com.moduta.mileage.domain.earn;

import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-12 적립 대조 저장소 JDBC 구현. */
@Repository
@RequiredArgsConstructor
class EarnReconcileRepositoryImpl implements EarnReconcileRepository {

    private final JdbcClient jdbc;

    @Override
    public void insertTenantIfAbsent(String tenantId) {
        jdbc.sql("""
                        INSERT INTO earn_reconcile_tenant (tenant_id, status)
                        VALUES (:tid, 'ACTIVE')
                        ON CONFLICT (tenant_id) DO NOTHING
                        """).param("tid", tenantId).update();
    }

    @Override
    public Optional<EarnReconcileTenantRow> findTenant(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, status, last_done_date, close_date,
                               no_response_days, last_no_response_date, closed_at
                        FROM earn_reconcile_tenant
                        WHERE tenant_id = :tid
                        """)
                .param("tid", tenantId)
                .query(EarnReconcileRepositoryImpl::mapTenantRow)
                .optional();
    }

    @Override
    public Optional<EarnReconcileTenantRow> lockTenant(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, status, last_done_date, close_date,
                               no_response_days, last_no_response_date, closed_at
                        FROM earn_reconcile_tenant
                        WHERE tenant_id = :tid
                        FOR UPDATE
                        """)
                .param("tid", tenantId)
                .query(EarnReconcileRepositoryImpl::mapTenantRow)
                .optional();
    }

    @Override
    public List<String> findActiveTenantIds() {
        return jdbc.sql("""
                        SELECT tenant_id
                        FROM earn_reconcile_tenant
                        WHERE status = 'ACTIVE'
                        ORDER BY tenant_id ASC
                        """).query(String.class).list();
    }

    @Override
    public List<String> findEligibleSnapshotTenantIds() {
        return jdbc.sql("""
                        SELECT s.tenant_id
                        FROM tenant_snapshot s
                        LEFT JOIN earn_reconcile_tenant t ON t.tenant_id = s.tenant_id
                        WHERE s.current_status IN ('ACTIVE', 'PAUSED', 'ENDED')
                          AND (t.tenant_id IS NULL OR t.status = 'ACTIVE')
                        ORDER BY s.tenant_id ASC
                        """).query(String.class).list();
    }

    @Override
    public void recordResponseAndCloseDate(String tenantId, @Nullable LocalDate closeDate) {
        jdbc.sql("""
                        UPDATE earn_reconcile_tenant
                        SET no_response_days = 0,
                            close_date = COALESCE(close_date, :closeDate)
                        WHERE tenant_id = :tid
                          AND status = 'ACTIVE'
                        """)
                .param("closeDate", closeDate == null ? null : Date.valueOf(closeDate))
                .param("tid", tenantId)
                .update();
    }

    @Override
    public void recordNoResponse(String tenantId, LocalDate todayKst) {
        jdbc.sql("""
                        UPDATE earn_reconcile_tenant
                        SET no_response_days = no_response_days + 1,
                            last_no_response_date = :today
                        WHERE tenant_id = :tid
                          AND status = 'ACTIVE'
                          AND last_no_response_date IS DISTINCT FROM :today
                        """)
                .param("today", Date.valueOf(todayKst))
                .param("tid", tenantId)
                .update();
    }

    @Override
    public boolean markTenantExcluded(String tenantId, Instant closedAt) {
        int updated = jdbc.sql("""
                        UPDATE earn_reconcile_tenant
                        SET status = 'EXCLUDED',
                            closed_at = :closedAt
                        WHERE tenant_id = :tid
                          AND status = 'ACTIVE'
                          AND close_date IS NULL
                        """)
                .param("closedAt", Timestamp.from(closedAt))
                .param("tid", tenantId)
                .update();
        return updated == 1;
    }

    @Override
    public void updateLastDoneDate(String tenantId, @Nullable LocalDate lastDoneDate) {
        jdbc.sql("""
                        UPDATE earn_reconcile_tenant
                        SET last_done_date = :lastDoneDate
                        WHERE tenant_id = :tid
                          AND status = 'ACTIVE'
                        """)
                .param("lastDoneDate", lastDoneDate == null ? null : Date.valueOf(lastDoneDate))
                .param("tid", tenantId)
                .update();
    }

    @Override
    public boolean markTenantClosed(String tenantId, LocalDate lastDoneDate, Instant closedAt) {
        int updated = jdbc.sql("""
                        UPDATE earn_reconcile_tenant
                        SET status = 'CLOSED',
                            last_done_date = :lastDoneDate,
                            closed_at = :closedAt
                        WHERE tenant_id = :tid
                          AND status = 'ACTIVE'
                          AND close_date IS NOT NULL
                          AND :lastDoneDate >= close_date
                        """)
                .param("lastDoneDate", Date.valueOf(lastDoneDate))
                .param("closedAt", Timestamp.from(closedAt))
                .param("tid", tenantId)
                .update();
        return updated == 1;
    }

    @Override
    public void insertDayIfAbsent(String tenantId, LocalDate targetDate) {
        jdbc.sql("""
                        INSERT INTO earn_reconcile_day (tenant_id, target_date, status)
                        VALUES (:tid, :targetDate, 'PENDING')
                        ON CONFLICT (tenant_id, target_date) DO NOTHING
                        """)
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public List<LocalDate> findPendingDates(String tenantId) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'PENDING'
                        ORDER BY target_date ASC
                        """).param("tid", tenantId).query(LocalDate.class).list();
    }

    @Override
    public Optional<LocalDate> findMaxTargetDate(String tenantId) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                        ORDER BY target_date DESC
                        LIMIT 1
                        """).param("tid", tenantId).query(LocalDate.class).optional();
    }

    @Override
    public Optional<LocalDate> findOldestPendingDate(String tenantId) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'PENDING'
                        ORDER BY target_date ASC
                        LIMIT 1
                        """).param("tid", tenantId).query(LocalDate.class).optional();
    }

    @Override
    public Optional<LocalDate> findMaxDoneDateBefore(String tenantId, LocalDate beforeExclusive) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'DONE'
                          AND target_date < :beforeDate
                        ORDER BY target_date DESC
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .param("beforeDate", Date.valueOf(beforeExclusive))
                .query(LocalDate.class)
                .optional();
    }

    @Override
    public Optional<LocalDate> findMaxDoneDate(String tenantId) {
        return jdbc.sql("""
                        SELECT target_date
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'DONE'
                        ORDER BY target_date DESC
                        LIMIT 1
                        """).param("tid", tenantId).query(LocalDate.class).optional();
    }

    @Override
    public int countPendingDays(String tenantId) {
        Integer count =
                jdbc.sql("""
                        SELECT COUNT(*)
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'PENDING'
                        """).param("tid", tenantId).query(Integer.class).single();
        return count == null ? 0 : count;
    }

    @Override
    public int countPendingDaysUpTo(String tenantId, LocalDate closeDate) {
        Integer count = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND status = 'PENDING'
                          AND target_date <= :closeDate
                        """)
                .param("tid", tenantId)
                .param("closeDate", Date.valueOf(closeDate))
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public boolean existsDoneDay(String tenantId, LocalDate targetDate) {
        return jdbc.sql("""
                        SELECT 1
                        FROM earn_reconcile_day
                        WHERE tenant_id = :tid
                          AND target_date = :targetDate
                          AND status = 'DONE'
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    @Override
    public void updateDayProgress(
            String tenantId,
            LocalDate targetDate,
            @Nullable Integer firstCount,
            @Nullable Integer firstLocalCount,
            @Nullable Integer correctionCount,
            @Nullable Integer correctionLocalCount,
            int filledDelta,
            boolean historyChecked) {
        jdbc.sql("""
                        UPDATE earn_reconcile_day
                        SET first_count = COALESCE(:firstCount, first_count),
                            first_local_count = COALESCE(:firstLocalCount, first_local_count),
                            correction_count = COALESCE(:corrCount, correction_count),
                            correction_local_count = COALESCE(:corrLocalCount, correction_local_count),
                            filled_count = filled_count + :filledDelta,
                            is_history_checked = :historyChecked
                        WHERE tenant_id = :tid
                          AND target_date = :targetDate
                          AND status = 'PENDING'
                        """)
                .param("firstCount", firstCount)
                .param("firstLocalCount", firstLocalCount)
                .param("corrCount", correctionCount)
                .param("corrLocalCount", correctionLocalCount)
                .param("filledDelta", Math.max(0, filledDelta))
                .param("historyChecked", historyChecked)
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public boolean markDayDone(
            String tenantId,
            LocalDate targetDate,
            int firstCount,
            int firstLocalCount,
            int correctionCount,
            int correctionLocalCount,
            int filledDelta,
            Instant completedAt) {
        int updated = jdbc.sql("""
                        UPDATE earn_reconcile_day
                        SET status = 'DONE',
                            first_count = :firstCount,
                            first_local_count = :firstLocalCount,
                            correction_count = :corrCount,
                            correction_local_count = :corrLocalCount,
                            filled_count = filled_count + :filledDelta,
                            is_history_checked = true,
                            completed_at = :completedAt
                        WHERE tenant_id = :tid
                          AND target_date = :targetDate
                          AND status = 'PENDING'
                        """)
                .param("firstCount", firstCount)
                .param("firstLocalCount", firstLocalCount)
                .param("corrCount", correctionCount)
                .param("corrLocalCount", correctionLocalCount)
                .param("filledDelta", Math.max(0, filledDelta))
                .param("completedAt", Timestamp.from(completedAt))
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .update();
        return updated == 1;
    }

    @Override
    public int countFirstByDate(String tenantId, LocalDate date) {
        Integer count = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM rental_earn
                        WHERE tenant_id = :tid
                          AND first_record_date = :targetDate
                        """)
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(date))
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public int countCorrectionByDate(String tenantId, LocalDate date) {
        Integer count = jdbc.sql("""
                        SELECT COUNT(*)
                        FROM rental_earn
                        WHERE tenant_id = :tid
                          AND correction_record_date = :targetDate
                        """)
                .param("tid", tenantId)
                .param("targetDate", Date.valueOf(date))
                .query(Integer.class)
                .single();
        return count == null ? 0 : count;
    }

    @Override
    public boolean existsWaitingHistory(String tenantId) {
        return jdbc.sql("""
                        SELECT 1
                        FROM rental_earn
                        WHERE tenant_id = :tid
                          AND status = 'WAITING'
                          AND is_waiting_history
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    @Override
    public List<String> findDoneRentalsWithHistoryMismatch(String tenantId) {
        return jdbc.sql("""
                        WITH changed_window AS (
                            SELECT MIN(h.applied_at) AS min_applied_at
                            FROM tenant_status_history h
                            WHERE h.tenant_id = :tid
                              AND h.previous_applied_no IS NOT NULL
                        )
                        SELECT r.rental_id
                        FROM rental_earn r
                        CROSS JOIN changed_window cw
                        LEFT JOIN LATERAL (
                            SELECT h.applied_no, h.is_earn_allowed
                            FROM tenant_status_history h
                            WHERE h.tenant_id = r.tenant_id
                              AND h.applied_at <= r.ride_started_at
                            ORDER BY h.applied_no DESC
                            LIMIT 1
                        ) rh ON true
                        LEFT JOIN LATERAL (
                            SELECT h.applied_no, h.is_earn_allowed
                            FROM tenant_status_history h
                            WHERE h.tenant_id = r.tenant_id
                              AND h.applied_at <= r.returned_at
                            ORDER BY h.applied_no DESC
                            LIMIT 1
                        ) reth ON true
                        WHERE r.tenant_id = :tid
                          AND cw.min_applied_at IS NOT NULL
                          AND (r.ride_started_at >= cw.min_applied_at OR r.returned_at >= cw.min_applied_at)
                          AND r.status = 'DONE'
                          AND r.skip_reason IS NULL
                          AND r.end_reason = 'RETURNED'
                          AND NOT r.is_late_return
                          AND r.returned_at IS NOT NULL
                          AND (
                              (rh.applied_no IS NOT NULL
                               AND r.rent_applied_no IS DISTINCT FROM rh.applied_no
                               AND (
                                   (r.rent_zero_reason = 'TENANT_STOPPED' AND rh.is_earn_allowed)
                                   OR (COALESCE(r.rent_paid, 0) > 0 AND NOT rh.is_earn_allowed)
                               )
                               AND NOT EXISTS (
                                   SELECT 1 FROM earn_recheck ec
                                   WHERE ec.tenant_id = r.tenant_id
                                     AND ec.rental_id = r.rental_id
                                     AND ec.earn_side = 'RENT'
                                     AND ec.applied_no = rh.applied_no
                               ))
                              OR
                              (reth.applied_no IS NOT NULL
                               AND r.return_applied_no IS DISTINCT FROM reth.applied_no
                               AND (
                                   (r.return_zero_reason = 'TENANT_STOPPED' AND reth.is_earn_allowed)
                                   OR (COALESCE(r.return_paid, 0) > 0 AND NOT reth.is_earn_allowed)
                               )
                               AND NOT EXISTS (
                                   SELECT 1 FROM earn_recheck ec
                                   WHERE ec.tenant_id = r.tenant_id
                                     AND ec.rental_id = r.rental_id
                                     AND ec.earn_side = 'RETURN'
                                     AND ec.applied_no = reth.applied_no
                               ))
                          )
                        ORDER BY r.returned_at ASC, r.rental_id ASC
                        """).param("tid", tenantId).query(String.class).list();
    }

    @Override
    public boolean insertRecheckIfAbsent(EarnRecheckInsert row) {
        int inserted = jdbc.sql("""
                        INSERT INTO earn_recheck (
                            tenant_id, rental_id, earn_side, applied_no, result,
                            paid_before, rejudged_amount, supplement_amount,
                            entry_id, anomaly_reason, checked_at
                        )
                        VALUES (
                            :tid, :rentalId, :side, :appliedNo, :result,
                            :paidBefore, :rejudgedAmount, :supplementAmount,
                            :entryId, :anomalyReason, :checkedAt
                        )
                        ON CONFLICT (tenant_id, rental_id, earn_side, applied_no) DO NOTHING
                        """)
                .param("tid", row.tenantId())
                .param("rentalId", row.rentalId())
                .param("side", row.earnSide().name())
                .param("appliedNo", row.appliedNo())
                .param("result", row.result())
                .param("paidBefore", row.paidBefore())
                .param("rejudgedAmount", row.rejudgedAmount())
                .param("supplementAmount", row.supplementAmount())
                .param("entryId", row.entryId())
                .param("anomalyReason", row.anomalyReason())
                .param("checkedAt", Timestamp.from(row.checkedAt()))
                .update();
        return inserted == 1;
    }

    @Override
    public boolean existsRecheck(String tenantId, String rentalId, EarnSide earnSide, long appliedNo) {
        return jdbc.sql("""
                        SELECT 1
                        FROM earn_recheck
                        WHERE tenant_id = :tid
                          AND rental_id = :rentalId
                          AND earn_side = :side
                          AND applied_no = :appliedNo
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .param("rentalId", rentalId)
                .param("side", earnSide.name())
                .param("appliedNo", appliedNo)
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    private static EarnReconcileTenantRow mapTenantRow(ResultSet rs, int rowNum) throws SQLException {
        Date lastDone = rs.getDate("last_done_date");
        Date closeDate = rs.getDate("close_date");
        Date lastNoResp = rs.getDate("last_no_response_date");
        Timestamp closedAt = rs.getTimestamp("closed_at");
        return new EarnReconcileTenantRow(
                rs.getString("tenant_id"),
                rs.getString("status"),
                lastDone == null ? null : lastDone.toLocalDate(),
                closeDate == null ? null : closeDate.toLocalDate(),
                rs.getInt("no_response_days"),
                lastNoResp == null ? null : lastNoResp.toLocalDate(),
                closedAt == null ? null : closedAt.toInstant());
    }
}
