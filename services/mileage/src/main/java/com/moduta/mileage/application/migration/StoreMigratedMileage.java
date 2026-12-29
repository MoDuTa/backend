package com.moduta.mileage.application.migration;

import static com.moduta.mileage.application.migration.MigrationValidationSupport.CONVERSION_RULE_V1;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.convertV1ToPoints;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.formatAmount;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.normalizeWalletSeq;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.parseAmount;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireCode;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireIdempotencyKeyMatches;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireNonBlank;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireSupportedUnit;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.requireTenantHeaderMatches;
import static com.moduta.mileage.application.migration.MigrationValidationSupport.sha256;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_INPUT_INVALID;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_MIGRATION_REQUEST_CONFLICT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.domain.migration.MigrationRepository;
import com.moduta.mileage.domain.migration.MigrationRepository.AccountRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationInsert;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRequestInsert;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRequestRow;
import com.moduta.mileage.domain.migration.MigrationRepository.MigrationRow;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-13 기존 서비스 마일리지 이관 저장(API-MIL-12, D-MIL-26·27·36·42·46).
 *
 * <p>같은 requestId와 같은 원본 기록(legacyOrgId, sourceSystemId, walletId, walletSeq, walletUnit)의
 * 2중 중복을 방지하며, 최초 저장 당시 값을 불변 반환한다. 서로 다른 회원이 같은 원본으로 동시 요청해
 * uq_mig_origin 충돌이 나면 롤백 후 새 트랜잭션에서 ORIGIN_CONFLICT/LINKED를 확정한다.
 */
@Service
@RequiredArgsConstructor
public class StoreMigratedMileage {

    private final MigrationRepository repository;
    private final TransactionTemplate transactionTemplate;
    private final BusinessNumbers businessNumbers;
    private final DatabaseTime databaseTime;

    public Result execute(@Nullable String headerTenantId, @Nullable String idempotencyKey, Command cmd) {
        ValidatedCommand v = validate(headerTenantId, idempotencyKey, cmd);
        try {
            return runInTx(v);
        } catch (DataIntegrityViolationException e) {
            // 동시 같은 requestId 또는 서로 다른 회원의 같은 원본 기록(uq_mig_origin) 경합 시 새 트랜잭션에서 재판정
            return runInTx(v);
        }
    }

    private Result runInTx(ValidatedCommand v) {
        Result result = transactionTemplate.execute(status -> storeInTx(v));
        if (result == null) {
            throw new IllegalStateException("이관 저장 결과가 비어 있습니다.");
        }
        return result;
    }

    private Result storeInTx(ValidatedCommand v) {
        // 잠금 순서 1: mileage_account (EV-ACC-04 및 API-MIL-13과 동일)
        AccountRow account = repository.lockOrCreateAccount(v.userId());
        Instant now = databaseTime.now();

        // 1) 같은 반영 요청 번호 재시도 확인 (확정 결과는 탈퇴 후에도 당시 값 그대로 반환)
        Optional<MigrationRequestRow> existingReqOpt = repository.findMigrationRequest(v.requestId());
        if (existingReqOpt.isPresent()) {
            MigrationRequestRow existingReq = existingReqOpt.get();
            if (!existingReq.contentHash().equals(v.requestHash())) {
                throw new BusinessException(MIL_MIGRATION_REQUEST_CONFLICT);
            }
            return toResultFromRequest(existingReq);
        }

        // 2) 다른 요청 번호의 같은 기존 서비스 포인트 기록 확인 (지자체 번호 제외, R-ITG-05)
        Optional<MigrationRow> existingOriginOpt = repository.findMigrationByOrigin(
                v.legacyOrgId(), v.sourceSystemId(), v.walletId(), v.walletSeq(), v.walletUnit());
        if (existingOriginOpt.isPresent()) {
            MigrationRow existingOrigin = existingOriginOpt.get();
            if (existingOrigin.userId().equals(v.userId())
                    && existingOrigin.contentHash().equals(v.originContentHash())) {
                repository.insertMigrationRequest(new MigrationRequestInsert(
                        v.requestId(),
                        v.tenantId(),
                        v.userId(),
                        v.requestHash(),
                        "LINKED",
                        existingOrigin.migrationId(),
                        null,
                        now));
                return fromMigration(v.requestId(), "LINKED", existingOrigin);
            }
            repository.insertMigrationRequest(new MigrationRequestInsert(
                    v.requestId(),
                    v.tenantId(),
                    v.userId(),
                    v.requestHash(),
                    "REJECTED",
                    null,
                    "ORIGIN_CONFLICT",
                    now));
            return Result.rejected(v.requestId(), "ORIGIN_CONFLICT");
        }

        // 3) 미확정 신규 요청은 탈퇴 확정 여부 확인 (E1)
        if (account.withdrawn()) {
            repository.insertMigrationRequest(new MigrationRequestInsert(
                    v.requestId(), v.tenantId(), v.userId(), v.requestHash(), "REJECTED", null, "WITHDRAWN", now));
            return Result.rejected(v.requestId(), "WITHDRAWN");
        }

        // 4) 신규 환산·잔액 반영·최초 결과 저장 (V1: 1점 = 1P 버림)
        int initialPoints = convertV1ToPoints(v.sourceAmount());
        long availableBefore = account.availableBalance();
        long heldAtStore = account.heldAmount();
        long availableAfter = availableBefore + initialPoints;
        String migrationId = businessNumbers.next();

        repository.insertMigration(new MigrationInsert(
                migrationId,
                v.requestId(),
                v.userId(),
                v.accountRequestId(),
                v.tenantId(),
                v.legacyOrgId(),
                v.sourceSystemId(),
                v.walletId(),
                v.walletSeq(),
                v.walletUnit(),
                v.sourceRecordId(),
                v.migrationRef(),
                v.closureRef(),
                v.closureConfirmedAt(),
                v.sourceVersion(),
                v.versionNo(),
                v.originContentHash(),
                v.sourceAmount(),
                v.originalExpiry(),
                CONVERSION_RULE_V1,
                initialPoints,
                now,
                availableBefore,
                availableAfter,
                heldAtStore));

        repository.insertMigrationRequest(new MigrationRequestInsert(
                v.requestId(), v.tenantId(), v.userId(), v.requestHash(), "STORED", migrationId, null, now));

        // E3: 환산 0P는 잔액·시민 내역·지자체 이관 집계 변동 없음
        if (initialPoints > 0) {
            repository.addMigratedBalance(v.userId(), initialPoints);
            repository.insertMigrateLedgerIfAbsent(
                    businessNumbers.next(), v.userId(), v.tenantId(), initialPoints, now, migrationId);
            repository.addTenantMigratedTotal(v.tenantId(), initialPoints);
        }

        MigrationRow stored = repository
                .findMigrationById(migrationId)
                .orElseThrow(() -> new IllegalStateException("저장한 migration 행을 찾을 수 없습니다: " + migrationId));
        return fromMigration(v.requestId(), "STORED", stored);
    }

    private Result toResultFromRequest(MigrationRequestRow req) {
        if ("REJECTED".equals(req.outcome())) {
            return Result.rejected(req.requestId(), req.rejectReason());
        }
        String migrationId = req.migrationId();
        if (migrationId == null) {
            throw new IllegalStateException("migration_request에 migration_id가 없습니다: " + req.requestId());
        }
        MigrationRow migration = repository
                .findMigrationById(migrationId)
                .orElseThrow(() -> new IllegalStateException("migration 행을 찾을 수 없습니다: " + migrationId));
        return fromMigration(req.requestId(), req.outcome(), migration);
    }

    static Result fromMigration(String requestId, String outcome, MigrationRow m) {
        return new Result(
                requestId,
                outcome,
                null,
                m.migrationId(),
                m.firstRequestId(),
                m.sourceRecordId(),
                m.userId(),
                m.storedAt(),
                formatAmount(m.sourceAmount()),
                m.walletUnit(),
                m.conversionRule(),
                m.initialPoints(),
                Long.toString(m.availableBefore()),
                Long.toString(m.availableAfter()),
                Long.toString(m.heldAtStore()));
    }

    private static ValidatedCommand validate(
            @Nullable String headerTenantId, @Nullable String idempotencyKey, Command cmd) {
        String tenantId = requireTenantHeaderMatches(headerTenantId, cmd.tenantId());
        String requestId = requireNonBlank(cmd.requestId(), 40, "requestId");
        requireIdempotencyKeyMatches(idempotencyKey, requestId);

        String legacyOrgId = requireCode(cmd.legacyOrgId(), "legacyOrgId");
        String sourceSystemId = requireCode(cmd.sourceSystemId(), "sourceSystemId");
        String closureRef = requireNonBlank(cmd.closureRef(), 40, "closureRef");
        if (cmd.closureConfirmedAt() == null) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "closureConfirmedAt이 필요합니다.");
        }
        String sourceVersion = requireNonBlank(cmd.sourceVersion(), 40, "sourceVersion");
        if (cmd.versionNo() == null || cmd.versionNo() < 0L) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "versionNo는 0 이상이어야 합니다.");
        }
        String migrationRef = requireNonBlank(cmd.migrationRef(), 40, "migrationRef");
        String userId = requireNonBlank(cmd.userId(), 40, "userId");
        String accountRequestId = requireNonBlank(cmd.accountRequestId(), 40, "accountRequestId");
        String sourceRecordId = requireNonBlank(cmd.sourceRecordId(), 80, "sourceRecordId");
        String walletId = requireNonBlank(cmd.walletId(), 80, "walletId");
        String walletSeq = normalizeWalletSeq(cmd.walletSeq());
        String walletUnit = requireSupportedUnit(cmd.walletUnit());
        BigDecimal sourceAmount = parseAmount(cmd.sourceAmount(), "sourceAmount");
        String originalExpiry = cmd.originalExpiry();
        if (originalExpiry != null && originalExpiry.length() > 200) {
            throw new BusinessException(MIL_MIGRATION_INPUT_INVALID, "originalExpiry는 200자 이하여야 합니다.");
        }

        String normalizedAmount = formatAmount(sourceAmount);
        String requestHash = sha256(
                requestId,
                tenantId,
                legacyOrgId,
                sourceSystemId,
                closureRef,
                cmd.closureConfirmedAt().toString(),
                sourceVersion,
                Long.toString(cmd.versionNo()),
                migrationRef,
                userId,
                accountRequestId,
                sourceRecordId,
                walletId,
                walletSeq,
                walletUnit,
                normalizedAmount,
                originalExpiry);
        // 다른 requestId의 같은 원본 비교: requestId와 재참여 시 바뀔 수 있는 tenantId를 제외한 소유자·업무 내용
        String originContentHash = sha256(
                userId,
                legacyOrgId,
                sourceSystemId,
                walletId,
                walletSeq,
                walletUnit,
                sourceRecordId,
                normalizedAmount,
                Long.toString(cmd.versionNo()),
                sourceVersion,
                originalExpiry);

        return new ValidatedCommand(
                requestId,
                tenantId,
                legacyOrgId,
                sourceSystemId,
                closureRef,
                cmd.closureConfirmedAt(),
                sourceVersion,
                cmd.versionNo(),
                migrationRef,
                userId,
                accountRequestId,
                sourceRecordId,
                walletId,
                walletSeq,
                walletUnit,
                sourceAmount,
                originalExpiry,
                requestHash,
                originContentHash);
    }

    private record ValidatedCommand(
            String requestId,
            String tenantId,
            String legacyOrgId,
            String sourceSystemId,
            String closureRef,
            Instant closureConfirmedAt,
            String sourceVersion,
            long versionNo,
            String migrationRef,
            String userId,
            String accountRequestId,
            String sourceRecordId,
            String walletId,
            String walletSeq,
            String walletUnit,
            BigDecimal sourceAmount,
            @Nullable String originalExpiry,
            String requestHash,
            String originContentHash) {}

    public record Command(
            @Nullable String requestId,
            @Nullable String tenantId,
            @Nullable String legacyOrgId,
            @Nullable String sourceSystemId,
            @Nullable String closureRef,
            @Nullable Instant closureConfirmedAt,
            @Nullable String sourceVersion,
            @Nullable Long versionNo,
            @Nullable String migrationRef,
            @Nullable String userId,
            @Nullable String accountRequestId,
            @Nullable String sourceRecordId,
            @Nullable String walletId,
            @Nullable String walletSeq,
            @Nullable String walletUnit,
            @Nullable String sourceAmount,
            @Nullable String originalExpiry) {}

    public record Result(
            String requestId,
            String outcome,
            @Nullable String rejectReason,
            @Nullable String migrationId,
            @Nullable String firstRequestId,
            @Nullable String sourceRecordId,
            @Nullable String userId,
            @Nullable Instant storedAt,
            @Nullable String sourceAmount,
            @Nullable String walletUnit,
            @Nullable String conversionRule,
            @Nullable Integer initialPoints,
            @Nullable String availableBefore,
            @Nullable String availableAfter,
            @Nullable String heldAtStore) {

        static Result rejected(String requestId, @Nullable String rejectReason) {
            return new Result(
                    requestId,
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
                    null,
                    null,
                    null,
                    null);
        }
    }
}
