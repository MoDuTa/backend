package com.moduta.report.application.closure;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.report.application.closure.dto.ApplyIntakeCompletedCommand;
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

/** F-RPT-07 회수 종결 결과 반영(EV-FOP-02 정비센터 입고 완료). */
@Component
@RequiredArgsConstructor
public class ApplyIntakeCompleted {

    private static final String BIKE_NO_PATTERN = "^[0-9]{3}-[0-9]{6}$";
    private static final int ID_MAX_LENGTH = 40;

    private final ReportRepository reportRepository;
    private final ClosureEventRepository closureEventRepository;
    private final ReportNoticeRepository noticeRepository;
    private final ReportEventPort reportEventPort;
    private final Clock clock;

    @Transactional
    public int execute(ApplyIntakeCompletedCommand command) {
        String bikeNo = requireBikeNo(command.getBikeNo());
        String intakeId = requireId(command.getIntakeId());
        String centerId = requireId(command.getCenterId());
        Instant completedAt = command.getCompletedAt().truncatedTo(ChronoUnit.MICROS);

        reportRepository.acquireBikeLock(bikeNo);

        Optional<Long> closureEventId = closureEventRepository.insertIntakeDoneIfAbsent(
                bikeNo, completedAt, intakeId, centerId, command.getSourceEventId());
        if (closureEventId.isEmpty()) {
            return 0;
        }

        List<ClosedReportRow> closed = reportRepository.closeOpenReportsByEvent(
                bikeNo,
                List.of(ReportType.BREAKDOWN, ReportType.LOSS),
                completedAt,
                true,
                CloseReason.INTAKE_DONE,
                closureEventId.get());
        closureEventRepository.updateClosedCount(closureEventId.get(), closed.size());

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (ClosedReportRow row : closed) {
            UUID eventId = reportEventPort.publishCloseNotice(
                    row.reportId(),
                    row.reporterId(),
                    row.reportType(),
                    row.bikeNo(),
                    CloseReason.INTAKE_DONE,
                    NoticeChannel.INBOX,
                    completedAt);
            noticeRepository.insertIfAbsent(
                    row.reportId(),
                    NoticeType.CLOSE_NOTICE,
                    now,
                    eventId,
                    null,
                    CloseReason.INTAKE_DONE,
                    NoticeChannel.INBOX);
        }
        return closed.size();
    }

    static String requireBikeNo(String bikeNo) {
        if (bikeNo == null || !bikeNo.matches(BIKE_NO_PATTERN)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return bikeNo;
    }

    static String requireId(String value) {
        if (value == null || value.isBlank() || value.strip().length() > ID_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return value.strip();
    }
}
