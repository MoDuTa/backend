package com.moduta.report.application.alert;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.NoticeType;
import com.moduta.report.domain.report.RealertScope;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportNoticeId;
import com.moduta.report.domain.report.ReportNoticeRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.TheftHoldRealertCandidateRow;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-09 도난 보류 신고 재알림(접수 후 24시간 초과 미종결·보류 유지 건 1회 발송). */
@Slf4j
@Component
@RequiredArgsConstructor
public class SendTheftHoldRealerts {

    private final ReportRepository reportRepository;
    private final ReportNoticeRepository noticeRepository;
    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final ReportEventPort reportEventPort;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transactionTemplate;

    public int execute() {
        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        Instant cutoff24h = now.minus(Report.LONG_UNPROCESSED_THRESHOLD);
        List<TheftHoldRealertCandidateRow> candidates = reportRepository.findTheftHoldRealertCandidates(cutoff24h);

        int sent = 0;
        for (TheftHoldRealertCandidateRow candidate : candidates) {
            try {
                Boolean recorded = transactionTemplate.execute(status -> sendOnce(candidate.reportId()));
                if (Boolean.TRUE.equals(recorded)) {
                    sent++;
                }
            } catch (RuntimeException e) {
                log.warn("도난 보류 재알림 처리 실패 reportId={}", candidate.reportId(), e);
            }
        }
        return sent;
    }

    private boolean sendOnce(String reportId) {
        reportRepository.lockReportForUpdate(reportId);

        Report report = reportRepository.findById(reportId).orElse(null);
        if (report == null
                || report.getIntakeStatus() != IntakeStatus.CONFIRMED
                || !report.getStatus().isOpen()
                || !report.isTheftHold()
                || report.getHoldReleasedAt() != null) {
            return false;
        }

        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
        if (!now.isAfter(report.getReceivedAt().plus(Report.LONG_UNPROCESSED_THRESHOLD))) {
            return false;
        }

        if (noticeRepository.existsById(new ReportNoticeId(reportId, NoticeType.THEFT_HOLD_REALERT))) {
            return false;
        }

        boolean tenantEnded = tenantSnapshotRepository
                .findSingleton()
                .map(TenantSnapshot::isEnded)
                .orElse(false);
        RealertScope scope = tenantEnded ? RealertScope.CENTRAL_ONLY : RealertScope.TENANT_AND_CENTRAL;

        UUID eventId = reportEventPort.publishTheftHoldRealert(reportId, scope, report.getReceivedAt(), now);
        int inserted = noticeRepository.insertIfAbsent(
                reportId, NoticeType.THEFT_HOLD_REALERT, now, eventId, scope, null, null);
        return inserted == 1;
    }
}
