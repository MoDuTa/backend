package com.moduta.mileage.application.migration;

import static com.moduta.mileage.application.migration.MigrationValidationSupport.convertV1ToPoints;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.formatAmount;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.parseAmount;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireCode;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireIdempotencyKeyMatches;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireNonBlank;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireSupportedUnit;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireTenantHeaderMatches;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.sha256;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_INPUT_INVALID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_NOT_FOUND;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_REQUEST_CONFLICT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.migration.MigrationRepository;
import com.moduta.mileage.domain.migration.MigrationRepository.AccountRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationAdjustmentInsert;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationAdjustmentRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-13 이관 금액 정정(API-MIL-13, D-MIL-30·39·40·42).
 *
 * <p>원본 최종 잔액과 직전 반영 환산 P의 차액만 1회 반영한다. 잠금 순서는 mileage_account → migration으로 고정해
 * 탈퇴 확정(EV-ACC-04)과 직렬화한다. 감액 시 이관 가용 잔액 부족은 음수·적립분 차감 없이 HELD로 보류하며,
 * 동일 requestId·동일 내용 재요청 시에만 재심사한다.
 */
@Service
@RequiredArgsConstructor
public class AdjustMigratedMileage {

    private final MigrationRepository repository;
    private final TransactionTemplate transactionTemplate;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    public Result execute(
            @Nullable String headerTenantId, @Nullable String idempotencyKey, String migrationId, Command cmd) {
        ValidatedCommand v = validate(headerTenantId, idempotencyKey, migrationId, cmd);
        try {
            return runInTx(v);
        } catch (DataIntegrityViolationException e) {
            return runInTx(v);
        }
    }

    private Result runInTx(ValidatedCommand v) {
        Result result = transactionTemplate.execute(status -> adjustInTx(v));
        if (result == null) {
            throw new IllegalStateException("이관 정정 결과가 비어 있습니다.");
        }
        return result;
    }

    private Result adjustInTx(ValidatedCommand v) {
        // 소유자 확인용 사전 조회(타인 자료 미노출: 없으면 404 MIL_MIGRATION_NOT_FOUND)
        MigrationRow preCheck = repository
                .findMigrationById(v.migrationId())
                .filter(m -> m.tenantId().equals(v.tenantId())
                        && m.legacyOrgId().equals(v.legacyOrgId())
                        && m.userId().equals(v.userId())
                        && m.walletUnit().equals(v.walletUnit()))
                .orElseThrow(() -> new BusinessException(MIL_MIGRATION_NOT_FOUND));

        // 잠금 순서 1: mileage_account → 2: migration (탈퇴 확정과 동일)
        AccountRow account = repository.lockOrCreateAccount(preCheck.userId());
        MigrationRow migration = repository
                .lockMigrationById(v.migrationId())
                .orElseThrow(() -> new BusinessException(MIL_MIGRATION_NOT_FOUND));
        Instant now = databaseTime.now();

        // 1) 같은 정정 요청 번호 확인
        Optional<MigrationAdjustmentRow> existingOpt = repository.findAdjustmentByRequestId(v.requestId());
        if (existingOpt.isPresent()) {
            MigrationAdjustmentRow existing = existingOpt.get();
            if (!existing.contentHash().equals(v.requestHash())) {
                throw new BusinessException(MIL_MIGRATION_REQUEST_CONFLICT);
            }
            if ("APPLIED".equals(existing.outcome()) || "REJECTED".equals(existing.outcome())) {
                return fromRow(existing, migration, null);
            }
            if ("LINKED".equals(existing.outcome())) {
                return resolveLinkedResult(existing, migration);
            }
            // HELD 동일 번호·동일 내용 재심사(E4)
            return reEvaluateHeld(existing, account, migration, v, now);
        }

        // 2) 최초 결과가 없는 신규 요청은 탈퇴 확정 여부부터 확인(E1)
        if (account.withdrawn()) {
            return insertRejected(v, migration, "WITHDRAWN", now);
        }

        // 3) 보류 포함 최신 접수 버전 비교(D-MIL-30)
        if (v.versionNo() < migration.receivedVersion()) {
            return insertRejected(v, migration, "STALE_VERSION", now);
        }
        if (v.versionNo() == migration.receivedVersion()) {
            Optional<MigrationAdjustmentRow> sameVerOpt =
                    repository.findActiveAdjustmentByMigrationAndVersion(v.migrationId(), v.versionNo());
            if (sameVerOpt.isPresent() && sameVersionContentMatches(sameVerOpt.get(), v)) {
                MigrationAdjustmentRow target = sameVerOpt.get();
                String adjustmentId = businessNumbers.next();
                repository.insertAdjustment(new MigrationAdjustmentInsert(
                        v.requestId(),
                        adjustmentId,
                        v.migrationId(),
                        v.userId(),
                        v.tenantId(),
                        v.versionNo(),
                        v.sourceVersion(),
                        v.finalAmount(),
                        v.walletUnit(),
                        v.reason(),
                        v.requestHash(),
                        "LINKED",
                        null,
                        target.requestId(),
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        now,
                        now));
                return new Result(
                        v.requestId(),
                        adjustmentId,
                        v.migrationId(),
                        v.userId(),
                        "LINKED",
                        null,
                        target.requestId(),
                        target.outcome(),
                        migration.appliedVersion(),
                        migration.receivedVersion(),
                        target.pointsBefore(),
                        target.pointsAfter(),
                        target.diffPoints(),
                        toStr(target.availableBefore()),
                        toStr(target.availableAfter()),
                        toStr(target.migratedAvailable()),
                        toStr(target.heldAmount()),
                        target.decidedAt());
            }
            return insertRejected(v, migration, "VERSION_CONFLICT", now);
        }

        // 4) 신규 상위 버전: 차액 계산 및 이관 가용 잔액 심사
        int pointsBefore = migration.currentPoints();
        int pointsAfter = convertV1ToPoints(v.finalAmount());
        int diffPoints = pointsAfter - pointsBefore;
        long migratedAvailable = account.availableMigrated();
        long heldAmount = account.heldAmount();
        String adjustmentId = businessNumbers.next();

        if (diffPoints < 0 && migratedAvailable < (long) -diffPoints) {
            // E5: 잔액 부족 · 관리자 확인 필요(HELD), 음수·적립분 차감 금지
            repository.updateMigrationReceivedVersion(v.migrationId(), v.versionNo());
            repository.insertAdjustment(new MigrationAdjustmentInsert(
                    v.requestId(),
                    adjustmentId,
                    v.migrationId(),
                    v.userId(),
                    v.tenantId(),
                    v.versionNo(),
                    v.sourceVersion(),
                    v.finalAmount(),
                    v.walletUnit(),
                    v.reason(),
                    v.requestHash(),
                    "HELD",
                    null,
                    null,
                    pointsBefore,
                    pointsAfter,
                    null,
                    null,
                    null,
                    migratedAvailable,
                    heldAmount,
                    now,
                    null));
            return new Result(
                    v.requestId(),
                    adjustmentId,
                    v.migrationId(),
                    v.userId(),
                    "HELD",
                    null,
                    null,
                    null,
                    migration.appliedVersion(),
                    v.versionNo(),
                    pointsBefore,
                    pointsAfter,
                    null,
                    null,
                    null,
                    Long.toString(migratedAvailable),
                    Long.toString(heldAmount),
                    null);
        }

        long availableBefore = account.availableBalance();
        long availableAfter = availableBefore + diffPoints;
        if (diffPoints != 0) {
            repository.addMigratedBalance(v.userId(), diffPoints);
            repository.insertMigrateAdjustLedgerIfAbsent(
                    businessNumbers.next(), v.userId(), v.tenantId(), diffPoints, now, v.migrationId(), adjustmentId);
            repository.addTenantMigratedTotal(v.tenantId(), diffPoints);
        }
        repository.updateMigrationAfterAdjustment(v.migrationId(), pointsAfter, v.versionNo(), v.versionNo(), now);
        repository.insertAdjustment(new MigrationAdjustmentInsert(
                v.requestId(),
                adjustmentId,
                v.migrationId(),
                v.userId(),
                v.tenantId(),
                v.versionNo(),
                v.sourceVersion(),
                v.finalAmount(),
                v.walletUnit(),
                v.reason(),
                v.requestHash(),
                "APPLIED",
                null,
                null,
                pointsBefore,
                pointsAfter,
                diffPoints,
                availableBefore,
                availableAfter,
                null,
                heldAmount,
                now,
                now));
        return new Result(
                v.requestId(),
                adjustmentId,
                v.migrationId(),
                v.userId(),
                "APPLIED",
                null,
                null,
                null,
                v.versionNo(),
                v.versionNo(),
                pointsBefore,
                pointsAfter,
                diffPoints,
                Long.toString(availableBefore),
                Long.toString(availableAfter),
                null,
                Long.toString(heldAmount),
                now);
    }

    private Result reEvaluateHeld(
            MigrationAdjustmentRow existing,
            AccountRow account,
            MigrationRow migration,
            ValidatedCommand v,
            Instant now) {
        if (account.withdrawn()) {
            repository.updateHeldAdjustmentRejected(existing.requestId(), "WITHDRAWN", now);
            MigrationAdjustmentRow updated =
                    repository.findAdjustmentByRequestId(existing.requestId()).orElseThrow();
            return fromRow(updated, migration, null);
        }
        if (migration.receivedVersion() > existing.versionNo()) {
            repository.updateHeldAdjustmentRejected(existing.requestId(), "STALE_VERSION", now);
            MigrationAdjustmentRow updated =
                    repository.findAdjustmentByRequestId(existing.requestId()).orElseThrow();
            return fromRow(updated, migration, null);
        }

        int pointsBefore = migration.currentPoints();
        int pointsAfter = convertV1ToPoints(v.finalAmount());
        int diffPoints = pointsAfter - pointsBefore;
        long migratedAvailable = account.availableMigrated();
        long heldAmount = account.heldAmount();

        if (diffPoints < 0 && migratedAvailable < (long) -diffPoints) {
            repository.updateHeldAdjustmentStillHeld(
                    existing.requestId(), pointsBefore, pointsAfter, migratedAvailable, heldAmount);
            return new Result(
                    existing.requestId(),
                    existing.adjustmentId(),
                    existing.migrationId(),
                    existing.userId(),
                    "HELD",
                    null,
                    null,
                    null,
                    migration.appliedVersion(),
                    migration.receivedVersion(),
                    pointsBefore,
                    pointsAfter,
                    null,
                    null,
                    null,
                    Long.toString(migratedAvailable),
                    Long.toString(heldAmount),
                    null);
        }

        long availableBefore = account.availableBalance();
        long availableAfter = availableBefore + diffPoints;
        if (diffPoints != 0) {
            repository.addMigratedBalance(v.userId(), diffPoints);
            repository.insertMigrateAdjustLedgerIfAbsent(
                    businessNumbers.next(),
                    v.userId(),
                    v.tenantId(),
                    diffPoints,
                    now,
                    v.migrationId(),
                    existing.adjustmentId());
            repository.addTenantMigratedTotal(v.tenantId(), diffPoints);
        }
        repository.updateMigrationAfterAdjustment(
                v.migrationId(), pointsAfter, existing.versionNo(), migration.receivedVersion(), now);
        repository.updateHeldAdjustmentApplied(
                existing.requestId(),
                pointsBefore,
                pointsAfter,
                diffPoints,
                availableBefore,
                availableAfter,
                heldAmount,
                now);
        return new Result(
                existing.requestId(),
                existing.adjustmentId(),
                existing.migrationId(),
                existing.userId(),
                "APPLIED",
                null,
                null,
                null,
                existing.versionNo(),
                migration.receivedVersion(),
                pointsBefore,
                pointsAfter,
                diffPoints,
                Long.toString(availableBefore),
                Long.toString(availableAfter),
                null,
                Long.toString(heldAmount),
                now);
    }

    private Result insertRejected(ValidatedCommand v, MigrationRow migration, String rejectReason, Instant now) {
        String adjustmentId = businessNumbers.next();
        repository.insertAdjustment(new MigrationAdjustmentInsert(
                v.requestId(),
                adjustmentId,
                v.migrationId(),
                v.userId(),
                v.tenantId(),
                v.versionNo(),
                v.sourceVersion(),
                v.finalAmount(),
                v.walletUnit(),
                v.reason(),
                v.requestHash(),
                "REJECTED",
                rejectReason,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                now,
                now));
        return new Result(
                v.requestId(),
                adjustmentId,
                v.migrationId(),
                v.userId(),
                "REJECTED",
                rejectReason,
                null,
                null,
                migration.appliedVersion(),
                migration.receivedVersion(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                now);
    }

    private Result resolveLinkedResult(MigrationAdjustmentRow linkedRow, MigrationRow migration) {
        String targetRequestId = linkedRow.linkedRequestId();
        if (targetRequestId == null) {
            throw new IllegalStateException("LINKED 정정 행에 linked_request_id가 없습니다: " + linkedRow.requestId());
        }
        MigrationAdjustmentRow target = repository
                .findAdjustmentByRequestId(targetRequestId)
                .orElseThrow(() -> new IllegalStateException("연결된 정정 행을 찾을 수 없습니다: " + targetRequestId));
        return new Result(
                linkedRow.requestId(),
                linkedRow.adjustmentId(),
                linkedRow.migrationId(),
                linkedRow.userId(),
                "LINKED",
                target.rejectReason(),
                target.requestId(),
                target.outcome(),
                migration.appliedVersion(),
                migration.receivedVersion(),
                target.pointsBefore(),
                target.pointsAfter(),
                target.diffPoints(),
                toStr(target.availableBefore()),
                toStr(target.availableAfter()),
                toStr(target.migratedAvailable()),
                toStr(target.heldAmount()),
                target.decidedAt());
    }

    static Result fromRow(MigrationAdjustmentRow row, MigrationRow migration, @Nullable String linkedOutcome) {
        return new Result(
                row.requestId(),
                row.adjustmentId(),
                row.migrationId(),
                row.userId(),
                row.outcome(),
                row.rejectReason(),
                row.linkedRequestId(),
                linkedOutcome,
                migration.appliedVersion(),
                migration.receivedVersion(),
                row.pointsBefore(),
                row.pointsAfter(),
                row.diffPoints(),
                toStr(row.availableBefore()),
                toStr(row.availableAfter()),
                toStr(row.migratedAvailable()),
                toStr(row.heldAmount()),
                row.decidedAt());
    }

    private static boolean sameVersionContentMatches(MigrationAdjustmentRow existing, ValidatedCommand v) {
        return existing.versionNo() == v.versionNo()
                && existing.sourceVersion().equals(v.sourceVersion())
                && formatAmount(existing.finalAmount()).equals(formatAmount(v.finalAmount()))
                && existing.walletUnit().equals(v.walletUnit())
                && Objects.equals(existing.reason(), v.reason());
    }

    private static @Nullable String toStr(@Nullable Long value) {
        return value == null ? null : Long.toString(value);
    }

    private static ValidatedCommand validate(
            @Nullable String headerTenantId, @Nullable String idempotencyKey, String migrationId, Command cmd) {
        String tenantId = requireTenantHeaderMatches(headerTenantId, cmd.tenantId());
        String requestId = requireNonBlank(cmd.requestId(), 40, "requestId");
        requireIdempotencyKeyMatches(idempotencyKey, requestId);

        String validMigrationId = requireNonBlank(migrationId, 40, "migrationId");
        String legacyOrgId = requireCode(cmd.legacyOrgId(), "legacyOrgId");
        String userId = requireNonBlank(cmd.userId(), 40, "userId");
        if (cmd.versionNo() == null || cmd.versionNo() < 1L) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "versionNo는 1 이상이어야 합니다.");
        }
        String sourceVersion = requireNonBlank(cmd.sourceVersion(), 40, "sourceVersion");
        BigDecimal finalAmount = parseAmount(cmd.finalAmount(), "finalAmount");
        String walletUnit = requireSupportedUnit(cmd.walletUnit());
        String reason = cmd.reason();
        if (reason != null && reason.length() > 300) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "reason은 300자 이하여야 합니다.");
        }

        String requestHash = sha256(
                requestId,
                validMigrationId,
                tenantId,
                legacyOrgId,
                userId,
                Long.toString(cmd.versionNo()),
                sourceVersion,
                formatAmount(finalAmount),
                walletUnit,
                reason);

        return new ValidatedCommand(
                requestId,
                validMigrationId,
                tenantId,
                legacyOrgId,
                userId,
                cmd.versionNo(),
                sourceVersion,
                finalAmount,
                walletUnit,
                reason,
                requestHash);
    }

    private record ValidatedCommand(
            String requestId,
            String migrationId,
            String tenantId,
            String legacyOrgId,
            String userId,
            long versionNo,
            String sourceVersion,
            BigDecimal finalAmount,
            String walletUnit,
            @Nullable String reason,
            String requestHash) {}

    public record Command(
            @Nullable String requestId,
            @Nullable String tenantId,
            @Nullable String legacyOrgId,
            @Nullable String userId,
            @Nullable Long versionNo,
            @Nullable String sourceVersion,
            @Nullable String finalAmount,
            @Nullable String walletUnit,
            @Nullable String reason) {}

    public record Result(
            String requestId,
            String adjustmentId,
            String migrationId,
            String userId,
            String outcome,
            @Nullable String rejectReason,
            @Nullable String linkedRequestId,
            @Nullable String linkedOutcome,
            long appliedVersion,
            long receivedVersion,
            @Nullable Integer pointsBefore,
            @Nullable Integer pointsAfter,
            @Nullable Integer diffPoints,
            @Nullable String availableBefore,
            @Nullable String availableAfter,
            @Nullable String migratedAvailable,
            @Nullable String heldAmount,
            @Nullable Instant decidedAt) {}
}
