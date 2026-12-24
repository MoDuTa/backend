package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPORT_NOT_FOUND;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.application.report.dto.AdminClosureResult;
import com.moduta.report.application.report.dto.AdminDecisionResult;
import com.moduta.report.application.report.dto.AdminReportDetailResult;
import com.moduta.report.domain.report.ReportDecision;
import com.moduta.report.domain.report.ReportDecisionRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.AdminReportDetailRow;
import com.moduta.report.domain.report.ReportStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-02 관리자·중앙 MASTER 신고 상세 조회. */
@Component
@RequiredArgsConstructor
public class GetAdminReport {

    private final ReportAccessGuard accessGuard;
    private final ReportRepository reportRepository;
    private final ReportDecisionRepository decisionRepository;
    private final Clock clock;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminReportDetailResult execute(
            AdminAccessScope scope, UserRole actorRole, @Nullable TenantId actorTenantId, String reportId) {
        accessGuard.checkAdminAccess(scope, actorRole, actorTenantId);

        AdminReportDetailRow row = reportRepository
                .findAdminReportDetail(reportId)
                .orElseThrow(() -> new BusinessException(RPT_REPORT_NOT_FOUND));

        List<AdminDecisionResult> decisions = decisionRepository.findByReportIdOrderByDecidedAtAsc(reportId).stream()
                .map(GetAdminReport::toDecisionResult)
                .toList();

        AdminClosureResult closure = null;
        if (row.status() == ReportStatus.CLOSED && row.closeReason() != null && row.closedAt() != null) {
            closure = AdminClosureResult.builder()
                    .closeReason(row.closeReason())
                    .closedAt(row.closedAt())
                    .centerId(row.closureCenterId())
                    .build();
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        return AdminReportDetailResult.builder()
                .reportId(row.reportId())
                .reportType(row.reportType())
                .subType(row.subType())
                .bikeNo(row.bikeNo())
                .status(row.status())
                .finalDecision(row.finalDecision())
                .hasReply(row.hasReply())
                .receivedAt(row.receivedAt())
                .elapsedMinutes(
                        ListAdminReports.computeElapsedMinutes(row.receivedAt(), row.status(), row.closedAt(), now))
                .longPending(ListAdminReports.isLongPending(row.status(), row.receivedAt(), now))
                .version(row.version())
                .reporterId(row.reporterId())
                .ridingAtReport(row.ridingAtReport())
                .lossInUse(row.lossInUse())
                .content(row.content())
                .locationLat(row.locationLat())
                .locationLng(row.locationLng())
                .lockedStationId(row.lockedStationId())
                .rentalId(row.rentalId())
                .rentRequestId(row.rentRequestId())
                .unlockTarget(row.unlockTarget())
                .intakeResult(row.intakeResult())
                .theftHold(row.theftHold())
                .holdReleasedAt(row.holdReleasedAt())
                .publicReply(row.publicReply())
                .repliedAt(row.repliedAt())
                .decisions(decisions)
                .closure(closure)
                .build();
    }

    private static AdminDecisionResult toDecisionResult(ReportDecision decision) {
        return AdminDecisionResult.builder()
                .decisionId(decision.getDecisionId())
                .decision(decision.getDecision())
                .decisionStatus(decision.getStatus())
                .handlingMethod(decision.getHandlingMethod())
                .returnStationId(decision.getReturnStationId())
                .siteResult(decision.getSiteResult())
                .siteCheckedAt(decision.getSiteCheckedAt())
                .siteStationId(decision.getSiteStationId())
                .memo(decision.getMemo())
                .actorId(decision.getActorId())
                .actorRole(decision.getActorRole())
                .decidedAt(decision.getDecidedAt())
                .rentalResult(decision.getRentalResult())
                .rejectCode(decision.getRejectCode())
                .resultDetail(decision.getResultDetail())
                .build();
    }
}
