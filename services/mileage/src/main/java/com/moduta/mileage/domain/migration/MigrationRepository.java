package com.moduta.mileage.domain.migration;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-MIL-09 회원 탈퇴 소멸 및 F-MIL-13 기존 서비스 마일리지 이관 저장·정정·조회 저장소. */
public interface MigrationRepository {

    AccountRow lockOrCreateAccount(String userId);

    boolean markAccountWithdrawn(String userId, Instant withdrawnAt);

    void addMigratedBalance(String userId, long delta);

    boolean insertWithdrawalExpireLedgerIfAbsent(
            String entryId,
            String userId,
            long totalExpired,
            long earnedExpired,
            long migratedExpired,
            Instant occurredAt);

    boolean insertMigrateLedgerIfAbsent(
            String entryId, String userId, String tenantId, int amount, Instant occurredAt, String migrationId);

    boolean insertMigrateAdjustLedgerIfAbsent(
            String entryId,
            String userId,
            String tenantId,
            int diffAmount,
            Instant occurredAt,
            String migrationId,
            String adjustmentId);

    void addAnnualExpiredEarned(int fiscalYear, long delta);

    void addTenantMigratedTotal(String tenantId, long delta);

    void addTenantExpiredTotal(String tenantId, long delta);

    Optional<MigrationRow> findMigrationById(String migrationId);

    Optional<MigrationRow> lockMigrationById(String migrationId);

    Optional<MigrationRow> findMigrationByOrigin(
            String legacyOrgId, String sourceSystemId, String walletId, String walletSeq, String walletUnit);

    List<MigrationRow> lockAvailableMigrationsByUser(String userId);

    void insertMigration(MigrationInsert row);

    void markMigrationExpired(String migrationId, long share, Instant expiredAt);

    void updateMigrationAfterAdjustment(
            String migrationId,
            int newCurrentPoints,
            long newAppliedVersion,
            long newReceivedVersion,
            Instant adjustedAt);

    void updateMigrationReceivedVersion(String migrationId, long newReceivedVersion);

    Optional<MigrationRequestRow> findMigrationRequest(String requestId);

    List<MigrationRequestRow> findMigrationRequestsByIds(String tenantId, List<String> requestIds);

    void insertMigrationRequest(MigrationRequestInsert row);

    Optional<MigrationAdjustmentRow> findAdjustmentByRequestId(String requestId);

    Optional<MigrationAdjustmentRow> findActiveAdjustmentByMigrationAndVersion(String migrationId, long versionNo);

    List<MigrationAdjustmentRow> findAdjustmentsByRequestIds(String tenantId, List<String> requestIds);

    void insertAdjustment(MigrationAdjustmentInsert row);

    void updateHeldAdjustmentApplied(
            String requestId,
            int pointsBefore,
            int pointsAfter,
            int diffPoints,
            long availableBefore,
            long availableAfter,
            long heldAmount,
            Instant decidedAt);

    void updateHeldAdjustmentStillHeld(
            String requestId, int pointsBefore, int pointsAfter, long migratedAvailable, long heldAmount);

    void updateHeldAdjustmentRejected(String requestId, String rejectReason, Instant decidedAt);

    int rejectAllHeldAdjustmentsOnWithdrawal(String userId, Instant withdrawnAt);

    record AccountRow(
            String userId,
            long earnedBalance,
            long migratedBalance,
            long heldEarned,
            long heldMigrated,
            boolean withdrawn,
            @Nullable Instant withdrawnAt) {

        public long totalBalance() {
            return earnedBalance + migratedBalance;
        }

        public long heldAmount() {
            return heldEarned + heldMigrated;
        }

        public long availableBalance() {
            return totalBalance() - heldAmount();
        }

        public long availableEarned() {
            return earnedBalance - heldEarned;
        }

        public long availableMigrated() {
            return migratedBalance - heldMigrated;
        }
    }

    record MigrationRow(
            String migrationId,
            String firstRequestId,
            String userId,
            String accountRequestId,
            String tenantId,
            String legacyOrgId,
            String sourceSystemId,
            String walletId,
            String walletSeq,
            String walletUnit,
            String sourceRecordId,
            String migrationRef,
            String closureRef,
            Instant closureConfirmedAt,
            String sourceVersion,
            long versionNo,
            String contentHash,
            BigDecimal sourceAmount,
            @Nullable String originalExpiry,
            String conversionRule,
            int initialPoints,
            int currentPoints,
            long appliedVersion,
            long receivedVersion,
            String status,
            Instant storedAt,
            long availableBefore,
            long availableAfter,
            long heldAtStore,
            @Nullable Instant adjustedAt,
            long expiredAmount,
            @Nullable Instant expiredAt) {}

    record MigrationInsert(
            String migrationId,
            String firstRequestId,
            String userId,
            String accountRequestId,
            String tenantId,
            String legacyOrgId,
            String sourceSystemId,
            String walletId,
            String walletSeq,
            String walletUnit,
            String sourceRecordId,
            String migrationRef,
            String closureRef,
            Instant closureConfirmedAt,
            String sourceVersion,
            long versionNo,
            String contentHash,
            BigDecimal sourceAmount,
            @Nullable String originalExpiry,
            String conversionRule,
            int initialPoints,
            Instant storedAt,
            long availableBefore,
            long availableAfter,
            long heldAtStore) {}

    record MigrationRequestRow(
            String requestId,
            String tenantId,
            String userId,
            String contentHash,
            String outcome,
            @Nullable String migrationId,
            @Nullable String rejectReason,
            Instant decidedAt) {}

    record MigrationRequestInsert(
            String requestId,
            String tenantId,
            String userId,
            String contentHash,
            String outcome,
            @Nullable String migrationId,
            @Nullable String rejectReason,
            Instant decidedAt) {}

    record MigrationAdjustmentRow(
            String requestId,
            String adjustmentId,
            String migrationId,
            String userId,
            String tenantId,
            long versionNo,
            String sourceVersion,
            BigDecimal finalAmount,
            String walletUnit,
            @Nullable String reason,
            String contentHash,
            String outcome,
            @Nullable String rejectReason,
            @Nullable String linkedRequestId,
            @Nullable Integer pointsBefore,
            @Nullable Integer pointsAfter,
            @Nullable Integer diffPoints,
            @Nullable Long availableBefore,
            @Nullable Long availableAfter,
            @Nullable Long migratedAvailable,
            @Nullable Long heldAmount,
            Instant receivedAt,
            int reviewCount,
            @Nullable Instant decidedAt) {}

    record MigrationAdjustmentInsert(
            String requestId,
            String adjustmentId,
            String migrationId,
            String userId,
            String tenantId,
            long versionNo,
            String sourceVersion,
            BigDecimal finalAmount,
            String walletUnit,
            @Nullable String reason,
            String contentHash,
            String outcome,
            @Nullable String rejectReason,
            @Nullable String linkedRequestId,
            @Nullable Integer pointsBefore,
            @Nullable Integer pointsAfter,
            @Nullable Integer diffPoints,
            @Nullable Long availableBefore,
            @Nullable Long availableAfter,
            @Nullable Long migratedAvailable,
            @Nullable Long heldAmount,
            Instant receivedAt,
            @Nullable Instant decidedAt) {}
}
