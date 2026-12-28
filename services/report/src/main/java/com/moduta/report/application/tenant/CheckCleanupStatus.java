package com.moduta.report.application.tenant;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.report.application.tenant.dto.CleanupCheckResult;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.CleanupCountsRow;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-08 지자체 운영 종료 정리 확인 조회(API-RPT-15). 미반영 시 응답과 별개로 사본 복구를 1회 실행한다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class CheckCleanupStatus {

    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final ReportRepository reportRepository;
    private final ReconcileTenantSnapshot reconcileTenantSnapshot;
    private final DeploymentNames deploymentNames;
    private final TransactionTemplate transactionTemplate;

    public CleanupCheckResult execute(long endAppliedNo) {
        if (endAppliedNo < 1) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        String tenantId = deploymentNames.tenantId().orElseThrow().value();
        CleanupCheckResult result = Objects.requireNonNull(transactionTemplate.execute(status -> {
            Optional<TenantSnapshot> snapshot = tenantSnapshotRepository.findSingleton();
            Long appliedNo = snapshot.map(TenantSnapshot::getAppliedNo).orElse(null);
            boolean endReflected =
                    snapshot.map(s -> s.isEndReflected(endAppliedNo)).orElse(false);

            if (!endReflected) {
                tenantSnapshotRepository.markRecheckNeededIfPresent();
            }

            CleanupCountsRow counts = reportRepository.countCleanupCounts();
            return CleanupCheckResult.builder()
                    .tenantId(tenantId)
                    .appliedNo(appliedNo)
                    .endReflected(endReflected)
                    .openReportCount(counts.openReportCount())
                    .pendingIntakeCount(counts.pendingIntakeCount())
                    .build();
        }));

        // F-RPT-08 E2: 응답 안에서 tenant를 부르지 않고, 응답과 별개로 1회 사본 대조를 수행한다.
        if (!result.isEndReflected()) {
            Thread.ofVirtual().name("report-tenant-reconcile").start(this::reconcileSafely);
        }
        return result;
    }

    private void reconcileSafely() {
        try {
            reconcileTenantSnapshot.execute();
        } catch (RuntimeException e) {
            log.warn("정리 확인 응답 후 지자체 상태 사본 복구 실패", e);
        }
    }
}
