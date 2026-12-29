package com.moduta.statistics.application.aggregate;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.aggregate.dto.ReflectTenantStatusChangedCommand;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-STT-03 통계 사전 집계 반영 (3단계: EV-TNT-02 지자체 상태 변경).
 *
 * <p>예정(SCHEDULE·REPLACE·CANCEL)은 latest_change_no로, 적용 확정(APPLY)은 applied_no로 따로 비교한다(D-STT-13).
 * 적용 이력에 공백이 있으면 트랜잭션 밖에서 API-TNT-31을 호출해 복구한다.
 */
@Service
@RequiredArgsConstructor
public class ReflectTenantStatusChanged {

    private static final String HISTORY_SOURCE_EVENT = "EVENT";

    private final TenantCopyRepository tenantCopyRepository;
    private final TenantHistoryChainAdvancer chainAdvancer;
    private final RecoverTenantStatusHistory recoverTenantStatusHistory;
    private final TransactionTemplate transactionTemplate;

    public void execute(ReflectTenantStatusChangedCommand command) {
        Boolean needsRecovery = transactionTemplate.execute(status -> applyInTransaction(command));
        if (Boolean.TRUE.equals(needsRecovery)) {
            recoverTenantStatusHistory.execute(command.getTenantId());
        }
    }

    private boolean applyInTransaction(ReflectTenantStatusChangedCommand command) {
        String tenantId = command.getTenantId();
        tenantCopyRepository.ensureSnapshotExists(tenantId);
        TenantSnapshotRow existing = tenantCopyRepository.lockSnapshot(tenantId);

        if (existing.currentStatus() == null) {
            // 처음 받아 상태 칸이 모두 비어 있으면 ck_tenant_status·ck_tenant_schedule을 만족하도록 함께 채운다(ERD 3.1).
            tenantCopyRepository.initializeStatusIfEmpty(
                    tenantId,
                    command.getOperationStatus(),
                    command.getAppliedNo(),
                    command.getAppliedAt(),
                    Math.max(command.getChangeNo(), command.getAppliedNo()),
                    command.getReservationNo(),
                    command.getScheduledStatus(),
                    command.getScheduledAt());
        } else {
            tenantCopyRepository.updateReservationIfNewer(
                    tenantId,
                    command.getChangeNo(),
                    command.getReservationNo(),
                    command.getScheduledStatus(),
                    command.getScheduledAt());
            if (command.isApply()) {
                tenantCopyRepository.updateAppliedStatusIfNewer(
                        tenantId, command.getOperationStatus(), command.getAppliedNo(), command.getAppliedAt());
            }
        }

        if (!command.isApply()) {
            return false;
        }

        if (isValidAppliedHistory(command)) {
            tenantCopyRepository.insertStatusHistoryIfAbsent(
                    tenantId,
                    command.getAppliedNo(),
                    command.getPreviousAppliedNo(),
                    command.getOperationStatus(),
                    command.getAppliedAt(),
                    HISTORY_SOURCE_EVENT);
        }

        TenantSnapshotRow refreshed = tenantCopyRepository.lockSnapshot(tenantId);
        long confirmed = chainAdvancer.advance(refreshed, null);
        Long appliedNo = refreshed.appliedNo();
        return appliedNo != null && confirmed < appliedNo;
    }

    private static boolean isValidAppliedHistory(ReflectTenantStatusChangedCommand command) {
        if (command.getAppliedNo() < 1) {
            return false;
        }
        if (command.getOperationStatus() == TenantStatus.REGISTERED) {
            return command.getPreviousAppliedNo() == null;
        }
        return command.getPreviousAppliedNo() != null && command.getPreviousAppliedNo() < command.getAppliedNo();
    }
}
