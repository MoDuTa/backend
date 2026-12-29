package com.moduta.mileage.domain.migration;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-09·13 회원 탈퇴 소멸·이관 저장·정정·조회 JDBC 저장소 구현. */
@Repository
@RequiredArgsConstructor
class MigrationRepositoryImpl implements MigrationRepository {

    private final JdbcClient jdbc;

    @Override
    public AccountRow lockOrCreateAccount(String userId) {
        jdbc.sql("INSERT INTO mileage_account (user_id) VALUES (:uid) ON CONFLICT (user_id) DO NOTHING")
                .param("uid", userId)
                .update();
        return jdbc.sql("""
                        SELECT user_id, earned_balance, migrated_balance, held_earned, held_migrated,
                               is_withdrawn, withdrawn_at
                        FROM mileage_account
                        WHERE user_id = :uid
                        FOR UPDATE
                        """)
                .param("uid", userId)
                .query(MigrationRepositoryImpl::mapAccountRow)
                .single();
    }

    @Override
    public boolean markAccountWithdrawn(String userId, Instant withdrawnAt) {
        int updated = jdbc.sql("""
                        UPDATE mileage_account
                        SET is_withdrawn = true,
                            withdrawn_at = :withdrawnAt,
                            earned_balance = held_earned,
                            migrated_balance = held_migrated
                        WHERE user_id = :uid
                          AND NOT is_withdrawn
                        """)
                .param("withdrawnAt", Timestamp.from(withdrawnAt))
                .param("uid", userId)
                .update();
        return updated == 1;
    }

    @Override
    public void addMigratedBalance(String userId, long delta) {
        if (delta == 0L) {
            return;
        }
        jdbc.sql("UPDATE mileage_account SET migrated_balance = migrated_balance + :delta WHERE user_id = :uid")
                .param("delta", delta)
                .param("uid", userId)
                .update();
    }

    @Override
    public boolean insertWithdrawalExpireLedgerIfAbsent(
            String entryId,
            String userId,
            long totalExpired,
            long earnedExpired,
            long migratedExpired,
            Instant occurredAt) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, expire_cause
                        )
                        VALUES (
                            :entryId, :uid, 'EXPIRE', NULL, :amount, :earnedDelta, :migratedDelta,
                            :occurredAt, 'WITHDRAWAL'
                        )
                        ON CONFLICT (user_id) WHERE expire_cause = 'WITHDRAWAL' DO NOTHING
                        """)
                .param("entryId", entryId)
                .param("uid", userId)
                .param("amount", -totalExpired)
                .param("earnedDelta", -earnedExpired)
                .param("migratedDelta", -migratedExpired)
                .param("occurredAt", Timestamp.from(occurredAt))
                .update();
        return inserted == 1;
    }

    @Override
    public boolean insertMigrateLedgerIfAbsent(
            String entryId, String userId, String tenantId, int amount, Instant occurredAt, String migrationId) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, migration_id
                        )
                        VALUES (
                            :entryId, :uid, 'MIGRATE', :tid, :amount, 0, :amount,
                            :occurredAt, :mid
                        )
                        ON CONFLICT (migration_id) WHERE entry_type = 'MIGRATE' DO NOTHING
                        """)
                .param("entryId", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amount", amount)
                .param("occurredAt", Timestamp.from(occurredAt))
                .param("mid", migrationId)
                .update();
        return inserted == 1;
    }

    @Override
    public boolean insertMigrateAdjustLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int diffAmount,
            Instant occurredAt,
            String migrationId,
            String adjustmentId) {
        int inserted = jdbc.sql("""
                        INSERT INTO mileage_ledger (
                            entry_id, user_id, entry_type, tenant_id, amount, earned_delta, migrated_delta,
                            occurred_at, migration_id, adjustment_id
                        )
                        VALUES (
                            :entryId, :uid, 'MIGRATE_ADJUST', :tid, :amount, 0, :amount,
                            :occurredAt, :mid, :adjId
                        )
                        ON CONFLICT (adjustment_id) WHERE adjustment_id IS NOT NULL DO NOTHING
                        """)
                .param("entryId", entryId)
                .param("uid", userId)
                .param("tid", tenantId)
                .param("amount", diffAmount)
                .param("occurredAt", Timestamp.from(occurredAt))
                .param("mid", migrationId)
                .param("adjId", adjustmentId)
                .update();
        return inserted == 1;
    }

    @Override
    public void addAnnualExpiredEarned(int fiscalYear, long delta) {
        if (delta <= 0L) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO annual_budget (fiscal_year, total_budget, expired_earned_total)
                        VALUES (:year, NULL, :delta)
                        ON CONFLICT (fiscal_year) DO UPDATE
                        SET expired_earned_total = annual_budget.expired_earned_total + EXCLUDED.expired_earned_total
                        """).param("year", fiscalYear).param("delta", delta).update();
    }

    @Override
    public void addTenantMigratedTotal(String tenantId, long delta) {
        if (delta == 0L) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO migration_tenant_total (tenant_id, migrated_total, expired_total)
                        VALUES (:tid, GREATEST(0, :delta), 0)
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET migrated_total = migration_tenant_total.migrated_total + :delta
                        """).param("tid", tenantId).param("delta", delta).update();
    }

    @Override
    public void addTenantExpiredTotal(String tenantId, long delta) {
        if (delta <= 0L) {
            return;
        }
        jdbc.sql("""
                        INSERT INTO migration_tenant_total (tenant_id, migrated_total, expired_total)
                        VALUES (:tid, 0, :delta)
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET expired_total = migration_tenant_total.expired_total + EXCLUDED.expired_total
                        """).param("tid", tenantId).param("delta", delta).update();
    }

    @Override
    public Optional<MigrationRow> findMigrationById(String migrationId) {
        return jdbc.sql(SELECT_MIGRATION + " WHERE migration_id = :mid")
                .param("mid", migrationId)
                .query(MigrationRepositoryImpl::mapMigrationRow)
                .optional();
    }

    @Override
    public Optional<MigrationRow> lockMigrationById(String migrationId) {
        return jdbc.sql(SELECT_MIGRATION + " WHERE migration_id = :mid FOR UPDATE")
                .param("mid", migrationId)
                .query(MigrationRepositoryImpl::mapMigrationRow)
                .optional();
    }

    @Override
    public Optional<MigrationRow> findMigrationByOrigin(
            String legacyOrgId, String sourceSystemId, String walletId, String walletSeq, String walletUnit) {
        return jdbc.sql(SELECT_MIGRATION + """
                         WHERE legacy_org_id = :orgId
                           AND source_system_id = :sysId
                           AND wallet_id = :walletId
                           AND wallet_seq = :walletSeq
                           AND wallet_unit = :walletUnit
                        """)
                .param("orgId", legacyOrgId)
                .param("sysId", sourceSystemId)
                .param("walletId", walletId)
                .param("walletSeq", walletSeq)
                .param("walletUnit", walletUnit)
                .query(MigrationRepositoryImpl::mapMigrationRow)
                .optional();
    }

    @Override
    public List<MigrationRow> lockAvailableMigrationsByUser(String userId) {
        return jdbc.sql(SELECT_MIGRATION + """
                         WHERE user_id = :uid
                           AND status = 'AVAILABLE'
                         ORDER BY stored_at DESC, migration_id DESC
                         FOR UPDATE
                        """)
                .param("uid", userId)
                .query(MigrationRepositoryImpl::mapMigrationRow)
                .list();
    }

    @Override
    public void insertMigration(MigrationInsert r) {
        jdbc.sql("""
                        INSERT INTO migration (
                            migration_id, first_request_id, user_id, account_request_id, tenant_id,
                            legacy_org_id, source_system_id, wallet_id, wallet_seq, wallet_unit,
                            source_record_id, migration_ref, closure_ref, closure_confirmed_at,
                            source_version, version_no, content_hash, source_amount, original_expiry,
                            conversion_rule, initial_points, current_points, applied_version, received_version,
                            status, stored_at, available_before, available_after, held_at_store
                        )
                        VALUES (
                            :mid, :firstReqId, :uid, :accReqId, :tid,
                            :orgId, :sysId, :walletId, :walletSeq, :walletUnit,
                            :srcRecId, :migRef, :closureRef, :closureAt,
                            :srcVer, :verNo, :hash, :srcAmt, :origExp,
                            :rule, :initPts, :initPts, :verNo, :verNo,
                            'AVAILABLE', :storedAt, :availBefore, :availAfter, :heldAtStore
                        )
                        """)
                .param("mid", r.migrationId())
                .param("firstReqId", r.firstRequestId())
                .param("uid", r.userId())
                .param("accReqId", r.accountRequestId())
                .param("tid", r.tenantId())
                .param("orgId", r.legacyOrgId())
                .param("sysId", r.sourceSystemId())
                .param("walletId", r.walletId())
                .param("walletSeq", r.walletSeq())
                .param("walletUnit", r.walletUnit())
                .param("srcRecId", r.sourceRecordId())
                .param("migRef", r.migrationRef())
                .param("closureRef", r.closureRef())
                .param("closureAt", Timestamp.from(r.closureConfirmedAt()))
                .param("srcVer", r.sourceVersion())
                .param("verNo", r.versionNo())
                .param("hash", r.contentHash())
                .param("srcAmt", r.sourceAmount())
                .param("origExp", r.originalExpiry())
                .param("rule", r.conversionRule())
                .param("initPts", r.initialPoints())
                .param("storedAt", Timestamp.from(r.storedAt()))
                .param("availBefore", r.availableBefore())
                .param("availAfter", r.availableAfter())
                .param("heldAtStore", r.heldAtStore())
                .update();
    }

    @Override
    public void markMigrationExpired(String migrationId, long share, Instant expiredAt) {
        jdbc.sql("""
                        UPDATE migration
                        SET status = 'EXPIRED',
                            expired_at = COALESCE(expired_at, :expiredAt),
                            expired_amount = expired_amount + :share
                        WHERE migration_id = :mid
                        """)
                .param("expiredAt", Timestamp.from(expiredAt))
                .param("share", share)
                .param("mid", migrationId)
                .update();
    }

    @Override
    public void updateMigrationAfterAdjustment(
            String migrationId,
            int newCurrentPoints,
            long newAppliedVersion,
            long newReceivedVersion,
            Instant adjustedAt) {
        jdbc.sql("""
                        UPDATE migration
                        SET current_points = :pts,
                            applied_version = :appVer,
                            received_version = GREATEST(received_version, :recVer),
                            adjusted_at = :adjAt
                        WHERE migration_id = :mid
                        """)
                .param("pts", newCurrentPoints)
                .param("appVer", newAppliedVersion)
                .param("recVer", newReceivedVersion)
                .param("adjAt", Timestamp.from(adjustedAt))
                .param("mid", migrationId)
                .update();
    }

    @Override
    public void updateMigrationReceivedVersion(String migrationId, long newReceivedVersion) {
        jdbc.sql("""
                        UPDATE migration
                        SET received_version = GREATEST(received_version, :recVer)
                        WHERE migration_id = :mid
                        """)
                .param("recVer", newReceivedVersion)
                .param("mid", migrationId)
                .update();
    }

    @Override
    public Optional<MigrationRequestRow> findMigrationRequest(String requestId) {
        return jdbc.sql("""
                        SELECT request_id, tenant_id, user_id, content_hash, outcome,
                               migration_id, reject_reason, decided_at
                        FROM migration_request
                        WHERE request_id = :reqId
                        """)
                .param("reqId", requestId)
                .query(MigrationRepositoryImpl::mapRequestRow)
                .optional();
    }

    @Override
    public List<MigrationRequestRow> findMigrationRequestsByIds(String tenantId, List<String> requestIds) {
        if (requestIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT request_id, tenant_id, user_id, content_hash, outcome,
                               migration_id, reject_reason, decided_at
                        FROM migration_request
                        WHERE tenant_id = :tid
                          AND request_id IN (:ids)
                        """)
                .param("tid", tenantId)
                .param("ids", requestIds)
                .query(MigrationRepositoryImpl::mapRequestRow)
                .list();
    }

    @Override
    public void insertMigrationRequest(MigrationRequestInsert r) {
        jdbc.sql("""
                        INSERT INTO migration_request (
                            request_id, tenant_id, user_id, content_hash, outcome,
                            migration_id, reject_reason, decided_at
                        )
                        VALUES (
                            :reqId, :tid, :uid, :hash, :outcome,
                            :mid, :rejectReason, :decidedAt
                        )
                        """)
                .param("reqId", r.requestId())
                .param("tid", r.tenantId())
                .param("uid", r.userId())
                .param("hash", r.contentHash())
                .param("outcome", r.outcome())
                .param("mid", r.migrationId())
                .param("rejectReason", r.rejectReason())
                .param("decidedAt", Timestamp.from(r.decidedAt()))
                .update();
    }

    @Override
    public Optional<MigrationAdjustmentRow> findAdjustmentByRequestId(String requestId) {
        return jdbc.sql(SELECT_ADJUSTMENT + " WHERE request_id = :reqId")
                .param("reqId", requestId)
                .query(MigrationRepositoryImpl::mapAdjustmentRow)
                .optional();
    }

    @Override
    public Optional<MigrationAdjustmentRow> findActiveAdjustmentByMigrationAndVersion(
            String migrationId, long versionNo) {
        return jdbc.sql(SELECT_ADJUSTMENT + """
                         WHERE migration_id = :mid
                           AND version_no = :verNo
                           AND outcome IN ('APPLIED', 'HELD')
                        """)
                .param("mid", migrationId)
                .param("verNo", versionNo)
                .query(MigrationRepositoryImpl::mapAdjustmentRow)
                .optional();
    }

    @Override
    public List<MigrationAdjustmentRow> findAdjustmentsByRequestIds(String tenantId, List<String> requestIds) {
        if (requestIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql(SELECT_ADJUSTMENT + " WHERE tenant_id = :tid AND request_id IN (:ids)")
                .param("tid", tenantId)
                .param("ids", requestIds)
                .query(MigrationRepositoryImpl::mapAdjustmentRow)
                .list();
    }

    @Override
    public void insertAdjustment(MigrationAdjustmentInsert r) {
        jdbc.sql("""
                        INSERT INTO migration_adjustment (
                            request_id, adjustment_id, migration_id, user_id, tenant_id,
                            version_no, source_version, final_amount, wallet_unit, reason,
                            content_hash, outcome, reject_reason, linked_request_id,
                            points_before, points_after, diff_points,
                            available_before, available_after, migrated_available, held_amount,
                            received_at, review_count, decided_at
                        )
                        VALUES (
                            :reqId, :adjId, :mid, :uid, :tid,
                            :verNo, :srcVer, :finalAmt, :unit, :reason,
                            :hash, :outcome, :rejectReason, :linkedReqId,
                            :ptsBefore, :ptsAfter, :diffPts,
                            :availBefore, :availAfter, :migAvail, :heldAmt,
                            :receivedAt, 0, :decidedAt
                        )
                        """)
                .param("reqId", r.requestId())
                .param("adjId", r.adjustmentId())
                .param("mid", r.migrationId())
                .param("uid", r.userId())
                .param("tid", r.tenantId())
                .param("verNo", r.versionNo())
                .param("srcVer", r.sourceVersion())
                .param("finalAmt", r.finalAmount())
                .param("unit", r.walletUnit())
                .param("reason", r.reason())
                .param("hash", r.contentHash())
                .param("outcome", r.outcome())
                .param("rejectReason", r.rejectReason())
                .param("linkedReqId", r.linkedRequestId())
                .param("ptsBefore", r.pointsBefore())
                .param("ptsAfter", r.pointsAfter())
                .param("diffPts", r.diffPoints())
                .param("availBefore", r.availableBefore())
                .param("availAfter", r.availableAfter())
                .param("migAvail", r.migratedAvailable())
                .param("heldAmt", r.heldAmount())
                .param("receivedAt", Timestamp.from(r.receivedAt()))
                .param("decidedAt", toTs(r.decidedAt()))
                .update();
    }

    @Override
    public void updateHeldAdjustmentApplied(
            String requestId,
            int pointsBefore,
            int pointsAfter,
            int diffPoints,
            long availableBefore,
            long availableAfter,
            long heldAmount,
            Instant decidedAt) {
        jdbc.sql("""
                        UPDATE migration_adjustment
                        SET outcome = 'APPLIED',
                            reject_reason = NULL,
                            points_before = :ptsBefore,
                            points_after = :ptsAfter,
                            diff_points = :diffPts,
                            available_before = :availBefore,
                            available_after = :availAfter,
                            migrated_available = NULL,
                            held_amount = :heldAmt,
                            review_count = review_count + 1,
                            decided_at = :decidedAt
                        WHERE request_id = :reqId
                          AND outcome = 'HELD'
                        """)
                .param("ptsBefore", pointsBefore)
                .param("ptsAfter", pointsAfter)
                .param("diffPts", diffPoints)
                .param("availBefore", availableBefore)
                .param("availAfter", availableAfter)
                .param("heldAmt", heldAmount)
                .param("decidedAt", Timestamp.from(decidedAt))
                .param("reqId", requestId)
                .update();
    }

    @Override
    public void updateHeldAdjustmentStillHeld(
            String requestId, int pointsBefore, int pointsAfter, long migratedAvailable, long heldAmount) {
        jdbc.sql("""
                        UPDATE migration_adjustment
                        SET points_before = :ptsBefore,
                            points_after = :ptsAfter,
                            migrated_available = :migAvail,
                            held_amount = :heldAmt,
                            review_count = review_count + 1
                        WHERE request_id = :reqId
                          AND outcome = 'HELD'
                        """)
                .param("ptsBefore", pointsBefore)
                .param("ptsAfter", pointsAfter)
                .param("migAvail", migratedAvailable)
                .param("heldAmt", heldAmount)
                .param("reqId", requestId)
                .update();
    }

    @Override
    public void updateHeldAdjustmentRejected(String requestId, String rejectReason, Instant decidedAt) {
        jdbc.sql("""
                        UPDATE migration_adjustment
                        SET outcome = 'REJECTED',
                            reject_reason = :reason,
                            review_count = review_count + 1,
                            decided_at = :decidedAt
                        WHERE request_id = :reqId
                          AND outcome = 'HELD'
                        """)
                .param("reason", rejectReason)
                .param("decidedAt", Timestamp.from(decidedAt))
                .param("reqId", requestId)
                .update();
    }

    @Override
    public int rejectAllHeldAdjustmentsOnWithdrawal(String userId, Instant withdrawnAt) {
        return jdbc.sql("""
                        UPDATE migration_adjustment
                        SET outcome = 'REJECTED',
                            reject_reason = 'WITHDRAWN',
                            decided_at = :withdrawnAt
                        WHERE user_id = :uid
                          AND outcome = 'HELD'
                        """)
                .param("withdrawnAt", Timestamp.from(withdrawnAt))
                .param("uid", userId)
                .update();
    }

    private static final String SELECT_MIGRATION = """
            SELECT migration_id, first_request_id, user_id, account_request_id, tenant_id,
                   legacy_org_id, source_system_id, wallet_id, wallet_seq, wallet_unit,
                   source_record_id, migration_ref, closure_ref, closure_confirmed_at,
                   source_version, version_no, content_hash, source_amount, original_expiry,
                   conversion_rule, initial_points, current_points, applied_version, received_version,
                   status, stored_at, available_before, available_after, held_at_store,
                   adjusted_at, expired_amount, expired_at
            FROM migration
            """;

    private static final String SELECT_ADJUSTMENT = """
            SELECT request_id, adjustment_id, migration_id, user_id, tenant_id,
                   version_no, source_version, final_amount, wallet_unit, reason,
                   content_hash, outcome, reject_reason, linked_request_id,
                   points_before, points_after, diff_points,
                   available_before, available_after, migrated_available, held_amount,
                   received_at, review_count, decided_at
            FROM migration_adjustment
            """;

    private static @Nullable Timestamp toTs(@Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }

    private static AccountRow mapAccountRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp withdrawnTs = rs.getTimestamp("withdrawn_at");
        return new AccountRow(
                rs.getString("user_id"),
                rs.getLong("earned_balance"),
                rs.getLong("migrated_balance"),
                rs.getLong("held_earned"),
                rs.getLong("held_migrated"),
                rs.getBoolean("is_withdrawn"),
                withdrawnTs == null ? null : withdrawnTs.toInstant());
    }

    private static MigrationRow mapMigrationRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp adjTs = rs.getTimestamp("adjusted_at");
        Timestamp expTs = rs.getTimestamp("expired_at");
        return new MigrationRow(
                rs.getString("migration_id"),
                rs.getString("first_request_id"),
                rs.getString("user_id"),
                rs.getString("account_request_id"),
                rs.getString("tenant_id"),
                rs.getString("legacy_org_id"),
                rs.getString("source_system_id"),
                rs.getString("wallet_id"),
                rs.getString("wallet_seq"),
                rs.getString("wallet_unit"),
                rs.getString("source_record_id"),
                rs.getString("migration_ref"),
                rs.getString("closure_ref"),
                rs.getTimestamp("closure_confirmed_at").toInstant(),
                rs.getString("source_version"),
                rs.getLong("version_no"),
                rs.getString("content_hash"),
                rs.getBigDecimal("source_amount"),
                rs.getString("original_expiry"),
                rs.getString("conversion_rule"),
                rs.getInt("initial_points"),
                rs.getInt("current_points"),
                rs.getLong("applied_version"),
                rs.getLong("received_version"),
                rs.getString("status"),
                rs.getTimestamp("stored_at").toInstant(),
                rs.getLong("available_before"),
                rs.getLong("available_after"),
                rs.getLong("held_at_store"),
                adjTs == null ? null : adjTs.toInstant(),
                rs.getLong("expired_amount"),
                expTs == null ? null : expTs.toInstant());
    }

    private static MigrationRequestRow mapRequestRow(ResultSet rs, int rowNum) throws SQLException {
        return new MigrationRequestRow(
                rs.getString("request_id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                rs.getString("content_hash"),
                rs.getString("outcome"),
                rs.getString("migration_id"),
                rs.getString("reject_reason"),
                rs.getTimestamp("decided_at").toInstant());
    }

    private static MigrationAdjustmentRow mapAdjustmentRow(ResultSet rs, int rowNum) throws SQLException {
        Timestamp decidedTs = rs.getTimestamp("decided_at");
        return new MigrationAdjustmentRow(
                rs.getString("request_id"),
                rs.getString("adjustment_id"),
                rs.getString("migration_id"),
                rs.getString("user_id"),
                rs.getString("tenant_id"),
                rs.getLong("version_no"),
                rs.getString("source_version"),
                rs.getBigDecimal("final_amount"),
                rs.getString("wallet_unit"),
                rs.getString("reason"),
                rs.getString("content_hash"),
                rs.getString("outcome"),
                rs.getString("reject_reason"),
                rs.getString("linked_request_id"),
                (Integer) rs.getObject("points_before"),
                (Integer) rs.getObject("points_after"),
                (Integer) rs.getObject("diff_points"),
                (Long) rs.getObject("available_before"),
                (Long) rs.getObject("available_after"),
                (Long) rs.getObject("migrated_available"),
                (Long) rs.getObject("held_amount"),
                rs.getTimestamp("received_at").toInstant(),
                rs.getInt("review_count"),
                decidedTs == null ? null : decidedTs.toInstant());
    }
}
