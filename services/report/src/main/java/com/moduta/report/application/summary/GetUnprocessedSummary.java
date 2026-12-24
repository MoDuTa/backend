package com.moduta.report.application.summary;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.application.report.ReportAccessGuard;
import com.moduta.report.application.summary.dto.UnprocessedSummaryResult;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.UnprocessedSummaryRow;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-05 지자체별 미처리·장기 미처리 신고 집계 조회. */
@Component
@RequiredArgsConstructor
public class GetUnprocessedSummary {

    private final ReportAccessGuard accessGuard;
    private final ReportRepository reportRepository;
    private final DeploymentNames deploymentNames;
    private final Clock clock;

    @Transactional(readOnly = true)
    public UnprocessedSummaryResult execute(UserRole actorRole) {
        accessGuard.checkCentralSummaryAccess(actorRole);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Instant longPendingCutoff = now.minus(Report.LONG_UNPROCESSED_THRESHOLD);
        UnprocessedSummaryRow counts = reportRepository.countUnprocessedSummary(longPendingCutoff);
        String tenantId = deploymentNames.tenantId().orElseThrow().value();

        return UnprocessedSummaryResult.builder()
                .tenantId(tenantId)
                .receivedCount(counts.receivedCount())
                .inProgressCount(counts.inProgressCount())
                .longPendingCount(counts.longPendingCount())
                .countedAt(now)
                .build();
    }
}
