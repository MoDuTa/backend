package com.moduta.report.application.tenant;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.report.application.port.TenantPort;
import com.moduta.report.application.port.TenantPort.TenantStatusSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-08 지자체 상태 사본 대조(API-TNT-29 호출 후 더 큰 적용·변경 번호만 반영). */
@Component
@RequiredArgsConstructor
public class ReconcileTenantSnapshot {

    private final TenantPort tenantPort;
    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final DeploymentNames deploymentNames;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transactionTemplate;

    public boolean execute() {
        String tenantId = deploymentNames.tenantId().orElseThrow().value();
        Optional<TenantStatusSnapshot> fetched = tenantPort.fetchStatus(tenantId);
        if (fetched.isEmpty()) {
            return false;
        }

        TenantStatusSnapshot snapshot = fetched.get();
        Boolean updated = transactionTemplate.execute(status -> {
            Instant reflectedAt = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
            int inserted = tenantSnapshotRepository.insertIfAbsent(
                    snapshot.operationStatus(),
                    snapshot.appliedNo(),
                    snapshot.appliedAt(),
                    reflectedAt,
                    snapshot.latestChangeNo(),
                    snapshot.reservationNo(),
                    snapshot.scheduledStatus(),
                    snapshot.scheduledAt());
            if (inserted == 0) {
                tenantSnapshotRepository.updateCurrentStatusIfNewer(
                        snapshot.operationStatus(), snapshot.appliedNo(), snapshot.appliedAt(), reflectedAt);
                tenantSnapshotRepository.updateScheduleIfNewer(
                        snapshot.latestChangeNo(),
                        snapshot.reservationNo(),
                        snapshot.scheduledStatus(),
                        snapshot.scheduledAt());
            }
            tenantSnapshotRepository.clearRecheckNeededIfPresent();
            return true;
        });
        return Boolean.TRUE.equals(updated);
    }
}
