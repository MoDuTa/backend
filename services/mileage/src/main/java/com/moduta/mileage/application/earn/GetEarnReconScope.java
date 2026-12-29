package com.moduta.mileage.application.earn;

import static com.moduta.mileage.domain.MileageErrorCode.MIL_INVALID_REQUEST;
import static com.moduta.mileage.domain.MileageErrorCode.MIL_TENANT_NOT_FOUND;

import com.moduta.common.core.error.BusinessException;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import com.moduta.mileage.domain.earn.EarnReconcileRepository;
import com.moduta.mileage.domain.earn.EarnReconcileRepository.EarnReconcileTenantRow;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-MIL-12 적립 대조의 마감 결과 조회(API-MIL-15, D-MIL-34·44).
 *
 * <p>읽기 전용으로 earn_reconcile_tenant와 earn_reconcile_day의 저장값만 응답한다.
 * 저장 코드 ACTIVE → ACTIVE, CLOSED → COMPLETED, EXCLUDED → NO_RESPONSE로 변환하며,
 * COMPLETED일 때만 isCompleted=true이다.
 */
@Service
@RequiredArgsConstructor
public class GetEarnReconScope {

    private static final Pattern TENANT_ID_PATTERN = Pattern.compile("^[0-9]{3}$");

    private final TenantSnapshotRepository snapshotRepository;
    private final EarnReconcileRepository earnReconcileRepository;

    @Transactional(readOnly = true)
    public Result execute(String rawTenantId) {
        if (rawTenantId == null || !TENANT_ID_PATTERN.matcher(rawTenantId).matches()) {
            throw new BusinessException(MIL_INVALID_REQUEST, "지자체 번호 형식이 올바르지 않습니다.");
        }
        Optional<TenantSnapshotRow> snapshotOpt = snapshotRepository.findByTenantId(rawTenantId);
        if (snapshotOpt.isEmpty() || snapshotOpt.get().currentStatus() == null) {
            throw new BusinessException(MIL_TENANT_NOT_FOUND);
        }

        Optional<EarnReconcileTenantRow> tenantOpt = earnReconcileRepository.findTenant(rawTenantId);
        if (tenantOpt.isEmpty()) {
            return new Result(rawTenantId, false, null, null, null, 0, 0, null);
        }

        EarnReconcileTenantRow row = tenantOpt.get();
        String scopeStatus = mapScopeStatus(row.status());
        boolean completed = "COMPLETED".equals(scopeStatus);
        int pendingCount = earnReconcileRepository.countPendingDays(rawTenantId);
        return new Result(
                rawTenantId,
                completed,
                scopeStatus,
                row.closeDate(),
                row.lastDoneDate(),
                pendingCount,
                row.noResponseDays(),
                row.closedAt());
    }

    private static String mapScopeStatus(String storedStatus) {
        return switch (storedStatus) {
            case "ACTIVE" -> "ACTIVE";
            case "CLOSED" -> "COMPLETED";
            case "EXCLUDED" -> "NO_RESPONSE";
            default -> throw new IllegalStateException("알 수 없는 earn_reconcile_tenant 상태: " + storedStatus);
        };
    }

    public record Result(
            String tenantId,
            boolean isCompleted,
            @Nullable String scopeStatus,
            @Nullable LocalDate closingDate,
            @Nullable LocalDate lastDoneDate,
            int pendingCount,
            int noResponseDays,
            @Nullable Instant closedAt) {}
}
