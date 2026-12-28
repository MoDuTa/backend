package com.moduta.report.application.closure;

import com.moduta.report.application.closure.dto.ApplyBreakdownClearedCommand;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.NoticeChannel;
import com.moduta.report.domain.report.NoticeType;
import com.moduta.report.domain.report.ReportNoticeRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.ClosedReportRow;
import com.moduta.report.domain.report.ReportType;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-07 회수 종결 결과 반영(EV-BIK-03 고장 신고 사유 해제). */
@Component
@RequiredArgsConstructor
public class ApplyBreakdownCleared {

    private final ReportRepository reportRepository;
    private final ClosureEventRepository closureEventRepository;
    private final ReportNoticeRepository noticeRepository;
    private final ReportEventPort reportEventPort;
    private final Clock clock;

    @Transactional
    public int execute(ApplyBreakdownClearedCommand command) {
        String bikeNo = ApplyIntakeCompleted.requireBikeNo(command.getBikeNo());
        Instant submittedAt = command.getSubmittedAt().truncatedTo(ChronoUnit.MICROS);

        reportRepository.acquireBikeLock(bikeNo);

        Optional<Long> closureEventId =
                closureEventRepository.insertBreakdownClearedIfAbsent(bikeNo, submittedAt, command.getSourceEventId());
        if (closureEventId.isEmpty()) {
            return 0;
        }

        List<ClosedReportRow> closed = reportRepository.closeOpenReportsByEvent(
                bikeNo,
                List.of(ReportType.BREAKDOWN),
                submittedAt,
                false,
                CloseReason.BREAKDOWN_CLEARED,
                closureEventId.get());
        closureEventRepository.updateClosedCount(closureEventId.get(), closed.size());

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (ClosedReportRow row : closed) {
            UUID eventId = reportEventPort.publishCloseNotice(
                    row.reportId(),
                    row.reporterId(),
                    row.reportType(),
                    row.bikeNo(),
                    CloseReason.BREAKDOWN_CLEARED,
                    NoticeChannel.INBOX,
                    submittedAt);
            noticeRepository.insertIfAbsent(
                    row.reportId(),
                    NoticeType.CLOSE_NOTICE,
                    now,
                    eventId,
                    null,
                    CloseReason.BREAKDOWN_CLEARED,
                    NoticeChannel.INBOX);
        }
        return closed.size();
    }
}
