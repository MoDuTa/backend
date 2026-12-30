package com.moduta.statistics.domain.recon;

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

/** F-STT-04 PostgreSQL 기반 일일 대조 저장소 구현. */
@Repository
@RequiredArgsConstructor
class ReconRepositoryImpl implements ReconRepository {

    private final JdbcClient jdbc;

    @Override
    public List<String> findEligibleScopeTenantIds() {
        return jdbc.sql("""
                SELECT tenant_id
                  FROM tenant_snapshot
                 WHERE is_listed = true
                    OR current_status IN ('ACTIVE', 'PAUSED', 'ENDED')
                UNION
                SELECT DISTINCT tenant_id FROM usage_daily
                UNION
                SELECT DISTINCT tenant_id FROM recon_pending
                 ORDER BY tenant_id ASC
                """).query(String.class).list();
    }

    @Override
    public void ensureScopeExists(String tenantId, String sourceService) {
        jdbc.sql("""
                INSERT INTO recon_scope (tenant_id, source_service)
                VALUES (:tenantId, :sourceService)
                ON CONFLICT (tenant_id, source_service) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .update();
    }

    @Override
    public int reopenCompletedScopesWithPending(String sourceService) {
        return jdbc.sql("""
                UPDATE recon_scope s
                   SET scope_status = 'ACTIVE',
                       closed_at = NULL
                 WHERE s.source_service = :sourceService
                   AND s.scope_status = 'COMPLETED'
                   AND EXISTS (
                       SELECT 1
                         FROM recon_pending p
                        WHERE p.tenant_id = s.tenant_id
                          AND p.recon_kind IN ('RENTAL', 'RESEND_LIST', 'UNUSED_LIST')
                   )
                """).param("sourceService", sourceService).update();
    }

    @Override
    public List<ReconScopeRow> findActiveScopes(String sourceService) {
        return jdbc.sql("""
                SELECT tenant_id, source_service, scope_status, closing_date,
                       last_done_date, last_batch_date, fail_streak, closed_at
                  FROM recon_scope
                 WHERE source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                 ORDER BY tenant_id ASC
                """)
                .param("sourceService", sourceService)
                .query(ReconRepositoryImpl::mapScope)
                .list();
    }

    @Override
    public Optional<ReconScopeRow> findScope(String tenantId, String sourceService) {
        return jdbc.sql("""
                SELECT tenant_id, source_service, scope_status, closing_date,
                       last_done_date, last_batch_date, fail_streak, closed_at
                  FROM recon_scope
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                """)
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .query(ReconRepositoryImpl::mapScope)
                .optional();
    }

    @Override
    public List<ReconScopeRow> findScopesByTenant(String tenantId) {
        return jdbc.sql("""
                SELECT tenant_id, source_service, scope_status, closing_date,
                       last_done_date, last_batch_date, fail_streak, closed_at
                  FROM recon_scope
                 WHERE tenant_id = :tenantId
                 ORDER BY source_service ASC
                """)
                .param("tenantId", tenantId)
                .query(ReconRepositoryImpl::mapScope)
                .list();
    }

    @Override
    public void recordClosingDate(String tenantId, String sourceService, LocalDate closingDate) {
        jdbc.sql("""
                UPDATE recon_scope
                   SET closing_date = :closingDate
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                """)
                .param("closingDate", Date.valueOf(closingDate))
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .update();
    }

    @Override
    public void recordResponse(
            String tenantId, String sourceService, LocalDate batchDate, @Nullable LocalDate doneDate) {
        if (doneDate == null) {
            jdbc.sql("""
                    UPDATE recon_scope
                       SET fail_streak = CASE
                               WHEN last_batch_date IS NULL OR last_batch_date < :batchDate THEN 0
                               ELSE fail_streak
                           END,
                           last_batch_date = CASE
                               WHEN last_batch_date IS NULL OR last_batch_date < :batchDate THEN :batchDate
                               ELSE last_batch_date
                           END
                     WHERE tenant_id = :tenantId
                       AND source_service = :sourceService
                       AND scope_status = 'ACTIVE'
                    """)
                    .param("batchDate", Date.valueOf(batchDate))
                    .param("tenantId", tenantId)
                    .param("sourceService", sourceService)
                    .update();
            return;
        }
        jdbc.sql("""
                UPDATE recon_scope
                   SET fail_streak = CASE
                           WHEN last_batch_date IS NULL OR last_batch_date < :batchDate THEN 0
                           ELSE fail_streak
                       END,
                       last_batch_date = CASE
                           WHEN last_batch_date IS NULL OR last_batch_date < :batchDate THEN :batchDate
                           ELSE last_batch_date
                       END,
                       last_done_date = CASE
                           WHEN last_done_date IS NULL OR last_done_date < :doneDate THEN :doneDate
                           ELSE last_done_date
                       END
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                """)
                .param("batchDate", Date.valueOf(batchDate))
                .param("doneDate", Date.valueOf(doneDate))
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .update();
    }

    @Override
    public int recordNoResponse(String tenantId, String sourceService, LocalDate batchDate) {
        return jdbc.sql("""
                UPDATE recon_scope
                   SET fail_streak = fail_streak + 1,
                       last_batch_date = :batchDate
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                   AND (last_batch_date IS NULL OR last_batch_date < :batchDate)
                """)
                .param("batchDate", Date.valueOf(batchDate))
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .update();
    }

    @Override
    public int completeScopeIfReady(String tenantId, String sourceService, Instant now) {
        return jdbc.sql("""
                UPDATE recon_scope
                   SET scope_status = 'COMPLETED',
                       closed_at = :now
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                   AND closing_date IS NOT NULL
                   AND last_done_date IS NOT NULL
                   AND last_done_date >= closing_date
                   AND NOT EXISTS (
                       SELECT 1
                         FROM recon_pending p
                        WHERE p.tenant_id = :tenantId
                          AND p.recon_kind IN ('RENTAL', 'RESEND_LIST', 'UNUSED_LIST')
                   )
                """)
                .param("now", Timestamp.from(now))
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .update();
    }

    @Override
    public int markScopeNoResponseIfExceeded(String tenantId, String sourceService, int threshold, Instant now) {
        return jdbc.sql("""
                UPDATE recon_scope
                   SET scope_status = 'NO_RESPONSE',
                       closed_at = :now
                 WHERE tenant_id = :tenantId
                   AND source_service = :sourceService
                   AND scope_status = 'ACTIVE'
                   AND closing_date IS NULL
                   AND fail_streak >= :threshold
                """)
                .param("now", Timestamp.from(now))
                .param("tenantId", tenantId)
                .param("sourceService", sourceService)
                .param("threshold", threshold)
                .update();
    }

    @Override
    public List<ReconPendingRow> findPending(String tenantId, String reconKind) {
        return jdbc.sql("""
                SELECT tenant_id, recon_kind, target_date, pending_reason
                  FROM recon_pending
                 WHERE tenant_id = :tenantId
                   AND recon_kind = :reconKind
                 ORDER BY target_date ASC
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .query((rs, rowNum) -> new ReconPendingRow(
                        rs.getString("tenant_id"),
                        rs.getString("recon_kind"),
                        rs.getDate("target_date").toLocalDate(),
                        rs.getString("pending_reason")))
                .list();
    }

    @Override
    public int countPendingByTenant(String tenantId) {
        return jdbc.sql("""
                SELECT COUNT(*)
                  FROM recon_pending
                 WHERE tenant_id = :tenantId
                """).param("tenantId", tenantId).query(Integer.class).single();
    }

    @Override
    public void insertPendingIfAbsent(
            String tenantId, String reconKind, LocalDate targetDate, String pendingReason, Instant requestedAt) {
        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason, requested_at)
                VALUES (:tenantId, :reconKind, :targetDate, :pendingReason, :requestedAt)
                ON CONFLICT (tenant_id, recon_kind, target_date) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .param("pendingReason", pendingReason)
                .param("requestedAt", Timestamp.from(requestedAt))
                .update();
    }

    @Override
    public void upsertCorrectionPending(
            String tenantId, String reconKind, LocalDate targetDate, String pendingReason, Instant requestedAt) {
        jdbc.sql("""
                INSERT INTO recon_pending (tenant_id, recon_kind, target_date, pending_reason, requested_at)
                VALUES (:tenantId, :reconKind, :targetDate, :pendingReason, :requestedAt)
                ON CONFLICT (tenant_id, recon_kind, target_date) DO UPDATE
                   SET pending_reason = EXCLUDED.pending_reason
                 WHERE recon_pending.pending_reason = 'RETRY'
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .param("pendingReason", pendingReason)
                .param("requestedAt", Timestamp.from(requestedAt))
                .update();
    }

    @Override
    public void deletePending(String tenantId, String reconKind, LocalDate targetDate) {
        jdbc.sql("""
                DELETE FROM recon_pending
                 WHERE tenant_id = :tenantId
                   AND recon_kind = :reconKind
                   AND target_date = :targetDate
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public void deleteAllPendingForTenant(String tenantId) {
        jdbc.sql("""
                DELETE FROM recon_pending
                 WHERE tenant_id = :tenantId
                """).param("tenantId", tenantId).update();
    }

    @Override
    public boolean existsBatchRun(String tenantId, String reconKind, LocalDate targetDate, LocalDate batchDate) {
        return Boolean.TRUE.equals(jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                      FROM recon_run
                     WHERE tenant_id = :tenantId
                       AND recon_kind = :reconKind
                       AND target_date = :targetDate
                       AND batch_date = :batchDate
                )
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .param("batchDate", Date.valueOf(batchDate))
                .query(Boolean.class)
                .single());
    }

    @Override
    public Optional<LocalDate> findMaxTargetDate(String tenantId, String reconKind) {
        return jdbc.sql("""
                SELECT MAX(target_date)
                  FROM recon_run
                 WHERE tenant_id = :tenantId
                   AND recon_kind = :reconKind
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .query((rs, rowNum) -> Optional.ofNullable(rs.getDate(1)).map(Date::toLocalDate))
                .single();
    }

    @Override
    public int insertDoneRunIfAbsent(
            String tenantId,
            String reconKind,
            LocalDate targetDate,
            LocalDate batchDate,
            String triggerReason,
            int sourceCount,
            int beforeCount,
            int afterCount,
            boolean adjusted,
            Instant finishedAt) {
        return jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, after_count, is_adjusted, finished_at
                )
                VALUES (
                    :tenantId, :reconKind, :targetDate, :batchDate, :triggerReason,
                    'DONE', :sourceCount, :beforeCount, :afterCount, :adjusted, :finishedAt
                )
                ON CONFLICT (tenant_id, recon_kind, target_date, batch_date) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .param("batchDate", Date.valueOf(batchDate))
                .param("triggerReason", triggerReason)
                .param("sourceCount", sourceCount)
                .param("beforeCount", beforeCount)
                .param("afterCount", afterCount)
                .param("adjusted", adjusted)
                .param("finishedAt", Timestamp.from(finishedAt))
                .update();
    }

    @Override
    public int insertFailedRunIfAbsent(
            String tenantId,
            String reconKind,
            LocalDate targetDate,
            LocalDate batchDate,
            String triggerReason,
            @Nullable Integer sourceCount,
            @Nullable Integer beforeCount,
            String failReason,
            Instant finishedAt) {
        return jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, source_count, before_count, is_adjusted, fail_reason, finished_at
                )
                VALUES (
                    :tenantId, :reconKind, :targetDate, :batchDate, :triggerReason,
                    'FAILED', :sourceCount, :beforeCount, false, :failReason, :finishedAt
                )
                ON CONFLICT (tenant_id, recon_kind, target_date, batch_date) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .param("batchDate", Date.valueOf(batchDate))
                .param("triggerReason", triggerReason)
                .param("sourceCount", sourceCount, Types.INTEGER)
                .param("beforeCount", beforeCount, Types.INTEGER)
                .param("failReason", failReason)
                .param("finishedAt", Timestamp.from(finishedAt))
                .update();
    }

    @Override
    public int expireStaleRebuildHold(String tenantId, LocalDate targetDate, Instant now) {
        return jdbc.sql("""
                UPDATE recon_run
                   SET status = 'FAILED',
                       fail_reason = 'HOLD_EXPIRED',
                       hold_expires_at = NULL,
                       finished_at = :now
                 WHERE tenant_id = :tenantId
                   AND recon_kind = 'RENTAL'
                   AND target_date = :targetDate
                   AND status = 'REBUILDING'
                   AND hold_expires_at < :now
                """)
                .param("now", Timestamp.from(now))
                .param("tenantId", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .update();
    }

    @Override
    public Optional<Long> tryStartRebuildHold(
            String tenantId, LocalDate targetDate, LocalDate batchDate, String triggerReason, Instant holdExpiresAt) {
        return jdbc.sql("""
                INSERT INTO recon_run (
                    tenant_id, recon_kind, target_date, batch_date, trigger_reason,
                    status, hold_expires_at, is_adjusted
                )
                VALUES (
                    :tenantId, 'RENTAL', :targetDate, :batchDate, :triggerReason,
                    'REBUILDING', :holdExpiresAt, false
                )
                ON CONFLICT DO NOTHING
                RETURNING recon_id
                """)
                .param("tenantId", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .param("batchDate", Date.valueOf(batchDate))
                .param("triggerReason", triggerReason)
                .param("holdExpiresAt", Timestamp.from(holdExpiresAt))
                .query(Long.class)
                .optional();
    }

    @Override
    public int completeRebuildRun(
            long reconId, int sourceCount, int beforeCount, int afterCount, boolean adjusted, Instant finishedAt) {
        return jdbc.sql("""
                UPDATE recon_run
                   SET status = 'DONE',
                       hold_expires_at = NULL,
                       source_count = :sourceCount,
                       before_count = :beforeCount,
                       after_count = :afterCount,
                       is_adjusted = :adjusted,
                       finished_at = :finishedAt
                 WHERE recon_id = :reconId
                   AND status = 'REBUILDING'
                """)
                .param("sourceCount", sourceCount)
                .param("beforeCount", beforeCount)
                .param("afterCount", afterCount)
                .param("adjusted", adjusted)
                .param("finishedAt", Timestamp.from(finishedAt))
                .param("reconId", reconId)
                .update();
    }

    @Override
    public int failRebuildRun(
            long reconId,
            @Nullable Integer sourceCount,
            @Nullable Integer beforeCount,
            String failReason,
            Instant finishedAt) {
        return jdbc.sql("""
                UPDATE recon_run
                   SET status = 'FAILED',
                       hold_expires_at = NULL,
                       source_count = :sourceCount,
                       before_count = :beforeCount,
                       fail_reason = :failReason,
                       finished_at = :finishedAt
                 WHERE recon_id = :reconId
                   AND status = 'REBUILDING'
                """)
                .param("sourceCount", sourceCount, Types.INTEGER)
                .param("beforeCount", beforeCount, Types.INTEGER)
                .param("failReason", failReason)
                .param("finishedAt", Timestamp.from(finishedAt))
                .param("reconId", reconId)
                .update();
    }

    @Override
    public int purgeExpiredReconRuns(LocalDate cutoffBatchDate) {
        return jdbc.sql("""
                DELETE FROM recon_run
                 WHERE batch_date < :cutoffBatchDate
                   AND status <> 'REBUILDING'
                """)
                .param("cutoffBatchDate", Date.valueOf(cutoffBatchDate))
                .update();
    }

    private static ReconScopeRow mapScope(ResultSet rs, int rowNum) throws SQLException {
        Date closingDate = rs.getDate("closing_date");
        Date lastDoneDate = rs.getDate("last_done_date");
        Date lastBatchDate = rs.getDate("last_batch_date");
        Timestamp closedAt = rs.getTimestamp("closed_at");
        return new ReconScopeRow(
                rs.getString("tenant_id"),
                rs.getString("source_service"),
                rs.getString("scope_status"),
                closingDate == null ? null : closingDate.toLocalDate(),
                lastDoneDate == null ? null : lastDoneDate.toLocalDate(),
                lastBatchDate == null ? null : lastBatchDate.toLocalDate(),
                rs.getInt("fail_streak"),
                closedAt == null ? null : closedAt.toInstant());
    }
}
