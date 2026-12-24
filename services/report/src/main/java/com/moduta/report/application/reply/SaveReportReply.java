package com.moduta.report.application.reply;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPLY_NOT_ALLOWED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPORT_NOT_FOUND;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_VERSION_CONFLICT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.application.reply.dto.SaveReportReplyCommand;
import com.moduta.report.application.reply.dto.SaveReportReplyResult;
import com.moduta.report.application.report.AdminAccessScope;
import com.moduta.report.application.report.ReportAccessGuard;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportReply;
import com.moduta.report.domain.report.ReportReplyRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.ReplyUpdateRow;
import com.moduta.report.domain.report.ReportStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-03 공개 답변 단독 등록 · 수정(A3). */
@Component
@RequiredArgsConstructor
public class SaveReportReply {

    private static final int REPLY_MAX_LENGTH = 500;

    private final ReportAccessGuard accessGuard;
    private final ReportRepository reportRepository;
    private final ReportReplyRepository replyRepository;
    private final ReportEventPort reportEventPort;
    private final Clock clock;

    @Transactional
    public SaveReportReplyResult execute(SaveReportReplyCommand command) {
        if (command.getVersion() < 1 || command.getPublicReply() == null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        String normalizedReply = command.getPublicReply().strip();
        if (normalizedReply.isEmpty() || normalizedReply.length() > REPLY_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        accessGuard.checkAdminAccess(command.getScope(), command.getActorRole(), command.getActorTenantId());

        Report report = reportRepository
                .findById(command.getReportId())
                .filter(found -> found.getIntakeStatus() == IntakeStatus.CONFIRMED)
                .orElseThrow(() -> new BusinessException(RPT_REPORT_NOT_FOUND));

        boolean openOnly = command.getScope() == AdminAccessScope.CENTRAL_MASTER;
        if (openOnly && report.getStatus() == ReportStatus.CLOSED) {
            throw new BusinessException(RPT_REPLY_NOT_ALLOWED);
        }

        report.verifyVersion(command.getVersion());

        if (normalizedReply.equals(report.getPublicReply())) {
            return SaveReportReplyResult.builder()
                    .reportId(report.getReportId())
                    .status(report.getStatus())
                    .version(report.getVersion())
                    .publicReply(Objects.requireNonNull(report.getPublicReply()))
                    .repliedAt(Objects.requireNonNull(report.getRepliedAt()))
                    .replySeq(report.getReplySeq())
                    .changeKind(null)
                    .build();
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ReplyUpdateRow updated = reportRepository
                .updateReplyIfVersionMatches(report.getReportId(), command.getVersion(), normalizedReply, now, openOnly)
                .orElseThrow(() -> new BusinessException(RPT_VERSION_CONFLICT));

        ReplyChangeKind changeKind = updated.replySeq() == 1 ? ReplyChangeKind.NEW : ReplyChangeKind.EDIT;
        UUID eventId = reportEventPort.publishReplyAlert(
                report.getReportId(),
                report.getReporterId(),
                report.getReportType(),
                updated.replySeq(),
                changeKind,
                now);
        replyRepository.save(ReportReply.create(
                report.getReportId(),
                updated.replySeq(),
                normalizedReply,
                null,
                command.getActorId(),
                command.getActorRole(),
                command.getRequestId(),
                updated.status(),
                now,
                eventId));

        return SaveReportReplyResult.builder()
                .reportId(report.getReportId())
                .status(updated.status())
                .version(updated.version())
                .publicReply(updated.publicReply())
                .repliedAt(updated.repliedAt())
                .replySeq(updated.replySeq())
                .changeKind(changeKind)
                .build();
    }
}
