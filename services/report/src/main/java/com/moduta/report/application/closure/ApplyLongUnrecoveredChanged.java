package com.moduta.report.application.closure;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.report.application.closure.dto.ApplyLongUnrecoveredChangedCommand;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.closure.UnrecoveredChangeRepository;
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

/** F-RPT-07 회수 종결 결과 반영(EV-RNT-04 장기 미회수 변경). */
@Component
@RequiredArgsConstructor
public class ApplyLongUnrecoveredChanged {

    private final ReportRepository reportRepository;
    private final UnrecoveredChangeRepository unrecoveredChangeRepository;
    private final ClosureEventRepository closureEventRepository;
    private final ReportNoticeRepository noticeRepository;
    private final ReportEventPort reportEventPort;
    private final Clock clock;

    @Transactional
    public int execute(ApplyLongUnrecoveredChangedCommand command) {
        String bikeNo = ApplyIntakeCompleted.requireBikeNo(command.getBikeNo());
        if (command.getLongChangeSeq() < 0) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        Instant changedAt = command.getChangedAt().truncatedTo(ChronoUnit.MICROS);

        reportRepository.acquireBikeLock(bikeNo);

        unrecoveredChangeRepository.insertIfAbsent(
                bikeNo, command.getLongChangeSeq(), command.isLongUnrecovered(), changedAt);

        if (!command.isLongUnrecovered()) {
            return 0;
        }

        Optional<Long> closureEventId = closureEventRepository.insertLongUnrecoveredIfAbsent(
                bikeNo, changedAt, command.getLongChangeSeq(), command.getSourceEventId());
        if (closureEventId.isEmpty()) {
            return 0;
        }

        List<ClosedReportRow> closed = reportRepository.closeOpenReportsByEvent(
                bikeNo,
                List.of(ReportType.BREAKDOWN, ReportType.LOSS),
                changedAt,
                false,
                CloseReason.LONG_UNRECOVERED,
                closureEventId.get());
        closureEventRepository.updateClosedCount(closureEventId.get(), closed.size());

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (ClosedReportRow row : closed) {
            UUID eventId = reportEventPort.publishCloseNotice(
                    row.reportId(),
                    row.reporterId(),
                    row.reportType(),
                    row.bikeNo(),
                    CloseReason.LONG_UNRECOVERED,
                    NoticeChannel.INBOX,
                    changedAt);
            noticeRepository.insertIfAbsent(
                    row.reportId(),
                    NoticeType.CLOSE_NOTICE,
                    now,
                    eventId,
                    null,
                    CloseReason.LONG_UNRECOVERED,
                    NoticeChannel.INBOX);
        }
        return closed.size();
    }
}
