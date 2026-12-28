package com.moduta.report.application.recovery;

import com.moduta.report.application.recovery.dto.RecoveryEligibilityResult;
import com.moduta.report.application.recovery.dto.RecoveryIneligibleReason;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportStatus;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-06 회수 대상 신고 상태 조회(회수 배정 전 단건 검증). */
@Component
@RequiredArgsConstructor
public class CheckRecoveryEligibility {

    private final ReportRepository reportRepository;

    @Transactional(readOnly = true)
    public RecoveryEligibilityResult execute(String reportId) {
        Optional<Report> found = reportRepository
                .findById(reportId)
                .filter(report -> report.getIntakeStatus() == IntakeStatus.CONFIRMED);
        if (found.isEmpty()) {
            return RecoveryEligibilityResult.builder()
                    .reportId(reportId)
                    .eligible(false)
                    .ineligibleReason(RecoveryIneligibleReason.REPORT_NOT_FOUND)
                    .build();
        }

        Report report = found.get();
        String summary = report.getContent() == null ? null : ListRecoveryTargets.summarizeContent(report.getContent());

        if (report.getStatus() != ReportStatus.IN_PROGRESS) {
            return RecoveryEligibilityResult.builder()
                    .reportId(report.getReportId())
                    .eligible(false)
                    .ineligibleReason(RecoveryIneligibleReason.NOT_IN_PROGRESS)
                    .bikeNo(report.getBikeNo())
                    .contentSummary(summary)
                    .status(report.getStatus())
                    .finalDecision(report.getFinalDecision())
                    .build();
        }

        if (report.getFinalDecision() != DecisionKind.RECOVERY_NEEDED) {
            return RecoveryEligibilityResult.builder()
                    .reportId(report.getReportId())
                    .eligible(false)
                    .ineligibleReason(RecoveryIneligibleReason.NOT_RECOVERY_DECISION)
                    .bikeNo(report.getBikeNo())
                    .contentSummary(summary)
                    .status(report.getStatus())
                    .finalDecision(report.getFinalDecision())
                    .build();
        }

        return RecoveryEligibilityResult.builder()
                .reportId(report.getReportId())
                .eligible(true)
                .ineligibleReason(null)
                .bikeNo(report.getBikeNo())
                .contentSummary(summary)
                .status(report.getStatus())
                .finalDecision(report.getFinalDecision())
                .build();
    }
}
