package com.moduta.mileage.application.target;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.mileage.application.port.StationTargetRejudgePort;
import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.HistoryVerification;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-05 지자체 상태 사본 일일 대조.
 *
 * <p>하루 한 번 지자체마다 tenant의 API-TNT-29를 호출해 현재 적용 번호·최신 변경 번호를 대조하고,
 * 누락된 이력이 있으면 API-TNT-31로 복구하며, 실제 상태가 바뀌었으면 대여소 대상을 재판정한다.
 */
@Service
public class ReconcileTenantSnapshots {

    private static final Logger log = LoggerFactory.getLogger(ReconcileTenantSnapshots.class);

    private final TenantPort tenantPort;
    private final TenantSnapshotRepository snapshotRepository;
    private final RecoverTenantStatusHistory recoverTenantStatusHistory;
    private final StationTargetRejudgePort rejudgeStationTargets;
    private final WaitingEarnProcessorPort waitingEarnProcessorPort;
    private final TransactionTemplate transactionTemplate;
    private final DatabaseTime databaseTime;
    private final List<String> configuredTenants;

    public ReconcileTenantSnapshots(
            TenantPort tenantPort,
            TenantSnapshotRepository snapshotRepository,
            RecoverTenantStatusHistory recoverTenantStatusHistory,
            StationTargetRejudgePort rejudgeStationTargets,
            WaitingEarnProcessorPort waitingEarnProcessorPort,
            TransactionTemplate transactionTemplate,
            DatabaseTime databaseTime,
            @Value("${moduta.tenants:}") List<String> configuredTenants) {
        this.tenantPort = tenantPort;
        this.snapshotRepository = snapshotRepository;
        this.recoverTenantStatusHistory = recoverTenantStatusHistory;
        this.rejudgeStationTargets = rejudgeStationTargets;
        this.waitingEarnProcessorPort = waitingEarnProcessorPort;
        this.transactionTemplate = transactionTemplate;
        this.databaseTime = databaseTime;
        this.configuredTenants = List.copyOf(configuredTenants);
    }

    /** 대조 대상 지자체 전체를 순회해 성공적으로 확인한 지자체 수를 돌려준다. */
    public int execute() {
        Set<String> tenantIds = new LinkedHashSet<>(snapshotRepository.findAllTenantIds());
        for (String configured : configuredTenants) {
            if (configured != null && !configured.isBlank()) {
                tenantIds.add(configured.strip());
            }
        }
        int reconciled = 0;
        for (String tenantId : tenantIds) {
            try {
                if (reconcileOne(tenantId)) {
                    reconciled++;
                }
            } catch (RuntimeException e) {
                log.warn("F-MIL-05 지자체 상태 사본 대조 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        return reconciled;
    }

    private boolean reconcileOne(String tenantId) {
        Optional<TenantStatusSnapshot> fetched = tenantPort.fetchStatus(tenantId);
        if (fetched.isEmpty()) {
            // 무응답·503·404: 현재 사본 유지, 다음 날 재시도
            return false;
        }
        TenantStatusSnapshot snap = fetched.get();
        SyncOutcome outcome = transactionTemplate.execute(status -> {
            Optional<TenantSnapshotRow> existing = snapshotRepository.lockByTenantId(tenantId);
            @Nullable
            Long prevAppliedNo = existing.map(TenantSnapshotRow::appliedNo).orElse(null);
            Instant now = databaseTime.now();

            snapshotRepository.upsertSnapshot(
                    tenantId,
                    true,
                    snap.operationStatus(),
                    snap.earnAllowed(),
                    snap.appliedNo(),
                    snap.appliedAt(),
                    snap.latestChangeNo(),
                    snap.reservationNo(),
                    snap.scheduledStatus(),
                    snap.scheduledEarnAllowed(),
                    snap.scheduledAt(),
                    now);
            HistoryVerification verification = snapshotRepository.recomputeHistoryVerification(tenantId, null);
            boolean currentAdvanced = prevAppliedNo == null || snap.appliedNo() > prevAppliedNo;
            return new SyncOutcome(currentAdvanced, verification.historyGap());
        });

        if (outcome == null) {
            return false;
        }
        if (outcome.historyGap()) {
            recoverTenantStatusHistory.execute(tenantId);
        } else {
            // 이력 복구 후 적립 재개만 실패해 남은 is_waiting_history=true 건도 다음 대조에서 이어서 처리한다
            try {
                waitingEarnProcessorPort.processWaitingHistory(tenantId);
            } catch (RuntimeException e) {
                log.warn("F-MIL-05 일일 대조 이력 대기 적립 재개 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        if (outcome.currentAdvanced()) {
            rejudgeStationTargets.rejudgeOnTenantApply(tenantId, snap.appliedNo(), snap.appliedAt());
        }
        return true;
    }

    private record SyncOutcome(boolean currentAdvanced, boolean historyGap) {}
}
