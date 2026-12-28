package com.moduta.mileage.application.target;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.HistoryVerification;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-05 지자체 상태 변경(EV-TNT-02) 반영.
 *
 * <p>예정(SCHEDULE·REPLACE·CANCEL)은 changeNo 기준으로 사본 예정만 갱신하고 대상을 바꾸지 않는다.
 * 적용 확정(APPLY)만 실제 상태·이력을 반영하며, 이력 누락이 감지되면 트랜잭션 밖에서 API-TNT-31로 복구하고,
 * 현재 적용 번호가 전진했을 때 실제 적용 시각(appliedAt)으로 대여소 대상을 재판정한다.
 */
@Service
@RequiredArgsConstructor
public class ApplyTenantStatusChanged {

    private final TenantSnapshotRepository snapshotRepository;
    private final RecoverTenantStatusHistory recoverTenantStatusHistory;
    private final StationTargetRejudgePort rejudgeStationTargets;
    private final TransactionTemplate transactionTemplate;

    public void execute(Command command) {
        ApplyResult result = transactionTemplate.execute(status -> applyInTransaction(command));
        if (result == null) {
            return;
        }
        if (result.historyGap()) {
            recoverTenantStatusHistory.execute(command.tenantId());
        }
        if (result.currentAdvanced() && command.appliedNo() != null && command.appliedAt() != null) {
            rejudgeStationTargets.rejudgeOnTenantApply(command.tenantId(), command.appliedNo(), command.appliedAt());
        }
    }

    private ApplyResult applyInTransaction(Command command) {
        Optional<TenantSnapshotRow> existing = snapshotRepository.lockByTenantId(command.tenantId());
        @Nullable
        Long prevAppliedNo = existing.map(TenantSnapshotRow::appliedNo).orElse(null);
        boolean isApply = "APPLY".equals(command.changeType());

        snapshotRepository.upsertSnapshot(
                command.tenantId(),
                isApply,
                command.operationStatus(),
                command.earnAllowed(),
                command.appliedNo(),
                command.appliedAt(),
                command.changeNo(),
                command.reservationNo(),
                command.scheduledStatus(),
                command.scheduledEarnAllowed(),
                command.scheduledAt(),
                null);

        boolean historyGap = existing.map(TenantSnapshotRow::historyGap).orElse(false);
        if (isApply
                && command.appliedNo() != null
                && command.operationStatus() != null
                && command.earnAllowed() != null
                && command.appliedAt() != null) {
            snapshotRepository.insertHistoryIfAbsent(
                    command.tenantId(),
                    command.appliedNo(),
                    command.previousAppliedNo(),
                    command.operationStatus(),
                    command.earnAllowed(),
                    command.appliedAt(),
                    "EVENT");
            HistoryVerification verification =
                    snapshotRepository.recomputeHistoryVerification(command.tenantId(), null);
            historyGap = verification.historyGap();
        }

        boolean currentAdvanced = isApply
                && command.appliedNo() != null
                && (prevAppliedNo == null || command.appliedNo() > prevAppliedNo);
        return new ApplyResult(currentAdvanced, historyGap);
    }

    private record ApplyResult(boolean currentAdvanced, boolean historyGap) {}

    public record Command(
            String tenantId,
            String changeType,
            long changeNo,
            @Nullable Long appliedNo,
            @Nullable Long previousAppliedNo,
            @Nullable TenantStatus operationStatus,
            @Nullable Boolean earnAllowed,
            @Nullable Instant appliedAt,
            @Nullable Long reservationNo,
            @Nullable TenantStatus scheduledStatus,
            @Nullable Boolean scheduledEarnAllowed,
            @Nullable Instant scheduledAt) {}
}
