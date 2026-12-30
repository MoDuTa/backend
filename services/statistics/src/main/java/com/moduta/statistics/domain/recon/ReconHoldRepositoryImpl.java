package com.moduta.statistics.domain.recon;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STT-03 E3 PostgreSQL 기반 재구성 보류 및 재대조 대상 저장소 구현. */
@Repository
@RequiredArgsConstructor
class ReconHoldRepositoryImpl implements ReconHoldRepository {

    private final JdbcClient jdbc;

    @Override
    public Optional<RebuildHold> findActiveHold(String tenantId, String reconKind, LocalDate targetDate) {
        return jdbc.sql("""
                SELECT recon_id, hold_expires_at
                  FROM recon_run
                 WHERE tenant_id = :tenantId
                   AND recon_kind = :reconKind
                   AND target_date = :targetDate
                   AND status = 'REBUILDING'
                   FOR UPDATE
                """)
                .param("tenantId", tenantId)
                .param("reconKind", reconKind)
                .param("targetDate", Date.valueOf(targetDate))
                .query((rs, rowNum) -> new RebuildHold(
                        rs.getLong("recon_id"),
                        rs.getTimestamp("hold_expires_at").toInstant()))
                .optional();
    }

    @Override
    public int expireHoldIfPast(long reconId, Instant now) {
        return jdbc.sql("""
                UPDATE recon_run
                   SET status = 'FAILED',
                       fail_reason = 'HOLD_EXPIRED',
                       hold_expires_at = NULL,
                       finished_at = :now
                 WHERE recon_id = :reconId
                   AND status = 'REBUILDING'
                   AND hold_expires_at < :now
                """)
                .param("reconId", reconId)
                .param("now", Timestamp.from(now))
                .update();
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
    public boolean isScopeClosedForDate(String tenantId, LocalDate targetDate) {
        return Boolean.TRUE.equals(jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                      FROM recon_scope
                     WHERE tenant_id = :tenantId
                       AND source_service = 'RENTAL'
                       AND (
                           scope_status = 'NO_RESPONSE'
                           OR (scope_status = 'COMPLETED' AND closing_date IS NOT NULL AND :targetDate <= closing_date)
                       )
                )
                """)
                .param("tenantId", tenantId)
                .param("targetDate", Date.valueOf(targetDate))
                .query(Boolean.class)
                .single());
    }
}
