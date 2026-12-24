package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPORT_NOT_FOUND;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.report.application.report.dto.MyReportDetailResult;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.MyReportDetailRow;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-04 내 신고 내역 · 답변 조회(상세). */
@Component
@RequiredArgsConstructor
public class GetMyReport {

    private final ReportRepository reportRepository;
    private final DeploymentNames deploymentNames;

    @Transactional(readOnly = true)
    public MyReportDetailResult execute(String reporterId, String reportId) {
        MyReportDetailRow row = reportRepository
                .findMyReportDetail(reporterId, reportId)
                .orElseThrow(() -> new BusinessException(RPT_REPORT_NOT_FOUND));
        String tenantId = deploymentNames.tenantId().orElseThrow().value();
        return MyReportDetailResult.builder()
                .reportId(row.reportId())
                .tenantId(tenantId)
                .reportType(row.reportType())
                .subType(row.subType())
                .bikeNo(row.bikeNo())
                .status(row.status())
                .intakeStatus(row.intakeStatus())
                .correctionPending(row.correctionPending())
                .closeReason(row.closeReason())
                .hasReply(row.hasReply())
                .receivedAt(row.receivedAt())
                .content(row.content())
                .locationLat(row.locationLat())
                .locationLng(row.locationLng())
                .rentalId(row.rentalId())
                .publicReply(row.publicReply())
                .repliedAt(row.repliedAt())
                .build();
    }
}
