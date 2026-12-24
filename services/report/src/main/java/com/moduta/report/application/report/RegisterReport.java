package com.moduta.report.application.report;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_BIKE_NOT_REGISTERED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_DUPLICATE_REPORT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_NO_REPORTABLE_RENTAL;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPORTER_MISMATCH;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REQUEST_KEY_CONFLICT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_SESSION_TYPE_INVALID;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_TENANT_MISMATCH;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_WITHDRAWING_NOT_ALLOWED;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.application.report.dto.RegisterReportCommand;
import com.moduta.report.application.report.dto.RegisterReportResult;
import com.moduta.report.domain.closure.ClosureCause;
import com.moduta.report.domain.closure.ClosureEvent;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.NoticeChannel;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportNotice;
import com.moduta.report.domain.report.ReportNoticeRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-01 시민 신고 등록 · 접수. */
@Component
@RequiredArgsConstructor
public class RegisterReport {

    private static final String SESSION_NORMAL = "NORMAL";
    private static final String SESSION_RESTRICTED = "PROCESSING_RESTRICTED";

    private final ReportRepository reportRepository;
    private final ReportNoticeRepository noticeRepository;
    private final ClosureEventRepository closureEventRepository;
    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final RentalPort rentalPort;
    private final ReportEventPort reportEventPort;
    private final DeploymentNames deploymentNames;
    private final BusinessNumbers businessNumbers;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public RegisterReportResult execute(RegisterReportCommand command) {
        String tenantId = deploymentNames.tenantId().orElseThrow().value();
        validateSession(command);
        validateCommandShape(command, tenantId);

        // 트랜잭션 1: 기존 요청 고유값 확인 또는 신규 신고 저장(rental 호출 유형은 PENDING)
        Preparation prep = prepareInTransaction(command, tenantId);
        if (prep.completedResult() != null) {
            return prep.completedResult();
        }
        Report pending = Objects.requireNonNull(prep.pendingReport());

        // 트랜잭션 밖: 지역 rental 동기 호출 (무응답 시 같은 신고 번호로 1회 즉시 재확인)
        RentalIntakeOutcome outcome = callRentalWithImmediateRetry(pending);

        // 트랜잭션 2: 결과 반영 및 아웃박스 알림 기록 (거절도 커밋 후 예외를 던진다)
        Finalization finalized = finalizeInTransaction(pending, outcome, tenantId);
        if (finalized.rejectionError() != null) {
            throw finalized.rejectionError();
        }
        return Objects.requireNonNull(finalized.result());
    }

    private Preparation prepareInTransaction(RegisterReportCommand command, String tenantId) {
        try {
            Preparation result = transactionTemplate.execute(status -> doPrepare(command, tenantId));
            return Objects.requireNonNull(result);
        } catch (DataIntegrityViolationException e) {
            String detail = rootMessage(e);
            if (detail.contains("uq_report_request")) {
                // 두 pod에 같은 요청 고유값이 동시에 들어온 경우 기존 행을 읽어 이어간다.
                Preparation existing = transactionTemplate.execute(status -> {
                    Report found = reportRepository
                            .findByReporterIdAndRequestKey(command.getReporterId(), command.getRequestKey())
                            .orElseThrow(() -> e);
                    return handleExistingReport(found, command, tenantId);
                });
                return Objects.requireNonNull(existing);
            }
            if (detail.contains("uq_report_rental")
                    || detail.contains("uq_report_rent_request")
                    || detail.contains("uq_report_bike_open")) {
                throw new BusinessException(RPT_DUPLICATE_REPORT);
            }
            throw e;
        }
    }

    private Preparation doPrepare(RegisterReportCommand command, String tenantId) {
        Optional<Report> existing =
                reportRepository.findByReporterIdAndRequestKey(command.getReporterId(), command.getRequestKey());
        if (existing.isPresent()) {
            return handleExistingReport(existing.get(), command, tenantId);
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String reportId = businessNumbers.next();
        Report report = buildNewReport(reportId, command, now);
        reportRepository.saveAndFlush(report);

        if (report.getIntakeStatus() == IntakeStatus.CONFIRMED) {
            recordNewReportNotice(report, now);
            return Preparation.completed(toResult(report, tenantId, true));
        }
        return Preparation.pending(report);
    }

    private Preparation handleExistingReport(Report existing, RegisterReportCommand command, String tenantId) {
        if (!matchesRequestTarget(existing, command)) {
            throw new BusinessException(RPT_REQUEST_KEY_CONFLICT);
        }
        if (existing.getIntakeStatus() == IntakeStatus.CONFIRMED) {
            return Preparation.completed(toResult(existing, tenantId, false));
        }
        if (existing.getIntakeStatus() == IntakeStatus.REJECTED) {
            throw mapRejectCodeToException(existing.getIntakeRejectCode(), existing.getCloseReason());
        }
        return Preparation.pending(existing);
    }

    private RentalIntakeOutcome callRentalWithImmediateRetry(Report pending) {
        RentalIntakeOutcome first = callRentalOnce(pending);
        if (first.kind() == RentalPort.Kind.UNAVAILABLE) {
            return callRentalOnce(pending);
        }
        return first;
    }

    private RentalIntakeOutcome callRentalOnce(Report pending) {
        return switch (pending.getReportType()) {
            case USAGE_RETURN -> {
                if (pending.getSubType() == ReportSubType.RETURN_ISSUE) {
                    yield rentalPort.reportReturnFailure(
                            pending.getReportId(),
                            pending.getReporterId(),
                            pending.getReceivedAt(),
                            Objects.requireNonNull(pending.getRentalId()),
                            Objects.requireNonNull(pending.getLocationLat()),
                            Objects.requireNonNull(pending.getLocationLng()),
                            pending.getLockedStationId(),
                            pending.getSessionEndEvidence(),
                            pending.getContent());
                }
                yield rentalPort.reportUnlockFailure(
                        pending.getReportId(),
                        pending.getReporterId(),
                        pending.getReceivedAt(),
                        Objects.requireNonNull(pending.getUnlockTarget()),
                        pending.getRentRequestId(),
                        pending.getRentalId(),
                        pending.getContent(),
                        pending.getLocationLat(),
                        pending.getLocationLng());
            }
            case LOSS ->
                rentalPort.reportTheft(
                        pending.getReportId(),
                        Objects.requireNonNull(pending.getRentalId()),
                        pending.getReporterId(),
                        pending.getReceivedAt());
            case BREAKDOWN ->
                rentalPort.reportBreakdown(
                        Objects.requireNonNull(pending.getBikeNo()),
                        pending.getReportId(),
                        Objects.requireNonNull(pending.getSubType()),
                        pending.getReceivedAt());
            case INQUIRY -> throw new IllegalStateException("기타 문의는 rental을 호출하지 않습니다");
        };
    }

    private Finalization finalizeInTransaction(Report pending, RentalIntakeOutcome outcome, String tenantId) {
        String reportId = pending.getReportId();
        Finalization result = transactionTemplate.execute(status -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

            if (outcome.kind() == RentalPort.Kind.UNAVAILABLE) {
                reportRepository.markPendingGuidedIfPending(reportId);
                Report refreshed = reportRepository.findById(reportId).orElseThrow();
                if (refreshed.getIntakeStatus() == IntakeStatus.REJECTED) {
                    return Finalization.rejected(
                            mapRejectCodeToException(refreshed.getIntakeRejectCode(), refreshed.getCloseReason()));
                }
                return Finalization.ok(toResult(refreshed, tenantId, false));
            }

            if (outcome.kind() == RentalPort.Kind.CONFIRMED) {
                String bikeNo = outcome.bikeNo() != null ? outcome.bikeNo() : pending.getBikeNo();
                if (bikeNo != null) {
                    reportRepository.acquireBikeLock(bikeNo);
                }
                int updated = reportRepository.confirmIntakeIfPending(
                        reportId,
                        outcome.result(),
                        outcome.bikeNo(),
                        outcome.ridingAtReport(),
                        outcome.theftHold(),
                        now);
                Report refreshed = reportRepository.findById(reportId).orElseThrow();
                if (updated == 1) {
                    recordNewReportNotice(refreshed, now);
                    closeIfAlreadyCoveredByClosureEvent(refreshed, now);
                    return Finalization.ok(toResult(refreshed, tenantId, true));
                }
                if (refreshed.getIntakeStatus() == IntakeStatus.REJECTED) {
                    return Finalization.rejected(
                            mapRejectCodeToException(refreshed.getIntakeRejectCode(), refreshed.getCloseReason()));
                }
                return Finalization.ok(toResult(refreshed, tenantId, false));
            }

            // REJECTED: 거절 상태와 뒤늦은 미등록 EV-RPT-04를 커밋한 뒤 예외를 던진다.
            String rejectCode = outcome.rejectCode() != null ? outcome.rejectCode() : "REJECTED";
            CloseReason closeReason =
                    ("BIKE_NOT_REGISTERED".equals(rejectCode) && pending.getReportType() == ReportType.BREAKDOWN)
                            ? CloseReason.UNREGISTERED_BIKE
                            : CloseReason.INTAKE_REJECTED;
            Optional<Boolean> rejectedPendingGuided = reportRepository.rejectIntakeIfPending(
                    reportId, outcome.result(), rejectCode, outcome.bikeNo(), closeReason, now);
            if (rejectedPendingGuided.orElse(false) && closeReason == CloseReason.UNREGISTERED_BIKE) {
                String bikeNo = Objects.requireNonNull(pending.getBikeNo());
                UUID eventId = reportEventPort.publishCloseNotice(
                        reportId,
                        pending.getReporterId(),
                        pending.getReportType(),
                        bikeNo,
                        CloseReason.UNREGISTERED_BIKE,
                        NoticeChannel.INBOX_PUSH,
                        now);
                noticeRepository.save(
                        ReportNotice.forCloseNotice(reportId, now, eventId, CloseReason.UNREGISTERED_BIKE));
            }
            return Finalization.rejected(mapRejectCodeToException(rejectCode, closeReason));
        });
        return Objects.requireNonNull(result);
    }

    private void recordNewReportNotice(Report report, Instant now) {
        boolean tenantEnded = tenantSnapshotRepository
                .findSingleton()
                .map(TenantSnapshot::isEnded)
                .orElse(false);
        UUID eventId = reportEventPort.publishNewReportAlert(
                report.getReportId(),
                report.getReportType(),
                report.getSubType(),
                report.isRidingAtReport(),
                report.isLossInUse(),
                tenantEnded,
                report.getReceivedAt());
        noticeRepository.save(ReportNotice.forNewReport(report.getReportId(), now, eventId));
    }

    private void closeIfAlreadyCoveredByClosureEvent(Report report, Instant now) {
        String bikeNo = report.getBikeNo();
        if (bikeNo == null
                || (report.getReportType() != ReportType.BREAKDOWN && report.getReportType() != ReportType.LOSS)) {
            return;
        }
        List<ClosureEvent> events = closureEventRepository.findByBikeNoAndBasisAtGreaterThanEqualOrderByBasisAtAsc(
                bikeNo, report.getReceivedAt());
        for (ClosureEvent event : events) {
            if (appliesToReport(event, report)) {
                CloseReason reason = event.getCause().toCloseReason();
                report.closeByEvent(reason, Objects.requireNonNull(event.getClosureEventId()), event.getBasisAt());
                reportRepository.save(report);
                UUID eventId = reportEventPort.publishCloseNotice(
                        report.getReportId(),
                        report.getReporterId(),
                        report.getReportType(),
                        bikeNo,
                        reason,
                        NoticeChannel.INBOX,
                        event.getBasisAt());
                noticeRepository.save(ReportNotice.forCloseNotice(report.getReportId(), now, eventId, reason));
                return;
            }
        }
    }

    private static boolean appliesToReport(ClosureEvent event, Report report) {
        ClosureCause cause = event.getCause();
        if (cause == ClosureCause.INTAKE_DONE) {
            return !event.getBasisAt().isBefore(report.getReceivedAt());
        }
        if (cause == ClosureCause.LONG_UNRECOVERED) {
            return event.getBasisAt().isAfter(report.getReceivedAt());
        }
        return cause == ClosureCause.BREAKDOWN_CLEARED
                && report.getReportType() == ReportType.BREAKDOWN
                && event.getBasisAt().isAfter(report.getReceivedAt());
    }

    private static void validateSession(RegisterReportCommand command) {
        String sessionType = command.getSessionType();
        if (!SESSION_NORMAL.equals(sessionType) && !SESSION_RESTRICTED.equals(sessionType)) {
            throw new BusinessException(RPT_SESSION_TYPE_INVALID);
        }
        if (SESSION_RESTRICTED.equals(sessionType)
                && (command.getReportType() != ReportType.USAGE_RETURN
                        || command.getSubType() != ReportSubType.RETURN_ISSUE)) {
            throw new BusinessException(RPT_WITHDRAWING_NOT_ALLOWED);
        }
    }

    private static void validateCommandShape(RegisterReportCommand command, String tenantId) {
        if (command.getRequestKey().isBlank() || command.getRequestKey().length() > 80) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        String prefix = tenantId + "-";
        switch (command.getReportType()) {
            case USAGE_RETURN -> {
                if (command.getSubType() == null || !command.getSubType().belongsTo(ReportType.USAGE_RETURN)) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
                if (command.getBikeNo() != null) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
                if (command.getSubType() == ReportSubType.RETURN_ISSUE) {
                    if (command.getRentalId() == null
                            || command.getRentRequestId() != null
                            || command.getUnlockTarget() != null
                            || command.getLocationLat() == null
                            || command.getLocationLng() == null) {
                        throw new BusinessException(RPT_INVALID_INPUT);
                    }
                    requireRentalOrRequestPrefix(command.getRentalId(), prefix);
                } else {
                    if (command.getLockedStationId() != null || command.getSessionEndEvidence() != null) {
                        throw new BusinessException(RPT_INVALID_INPUT);
                    }
                    if (command.getUnlockTarget() == null) {
                        throw new BusinessException(RPT_INVALID_INPUT);
                    }
                    if (command.getRentalId() != null) {
                        requireRentalOrRequestPrefix(command.getRentalId(), prefix);
                    }
                    if (command.getRentRequestId() != null) {
                        requireRentalOrRequestPrefix(command.getRentRequestId(), prefix);
                    }
                }
            }
            case BREAKDOWN -> {
                if (command.getSubType() == null
                        || !command.getSubType().belongsTo(ReportType.BREAKDOWN)
                        || command.getBikeNo() == null
                        || command.getContent() == null
                        || command.getRentalId() != null
                        || command.getRentRequestId() != null
                        || command.getUnlockTarget() != null
                        || command.getLocationLat() != null
                        || command.getLocationLng() != null
                        || command.getLockedStationId() != null
                        || command.getSessionEndEvidence() != null) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
                requireBikeNoPrefix(command.getBikeNo(), prefix);
            }
            case LOSS -> {
                if (command.getSubType() != null
                        || command.getContent() == null
                        || command.getRentRequestId() != null
                        || command.getUnlockTarget() != null
                        || command.getLocationLat() != null
                        || command.getLocationLng() != null
                        || command.getLockedStationId() != null
                        || command.getSessionEndEvidence() != null) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
                boolean hasRental = command.getRentalId() != null;
                boolean hasBike = command.getBikeNo() != null;
                if (hasRental == hasBike) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
                if (command.getRentalId() != null) {
                    requireRentalOrRequestPrefix(command.getRentalId(), prefix);
                }
                if (command.getBikeNo() != null) {
                    requireBikeNoPrefix(command.getBikeNo(), prefix);
                }
            }
            case INQUIRY -> {
                if (command.getSubType() != null
                        || command.getContent() == null
                        || command.getBikeNo() != null
                        || command.getRentalId() != null
                        || command.getRentRequestId() != null
                        || command.getUnlockTarget() != null
                        || command.getLocationLat() != null
                        || command.getLocationLng() != null
                        || command.getLockedStationId() != null
                        || command.getSessionEndEvidence() != null) {
                    throw new BusinessException(RPT_INVALID_INPUT);
                }
            }
        }
    }

    private static void requireBikeNoPrefix(String bikeNo, String prefix) {
        if (!bikeNo.matches("^[0-9]{3}-[0-9]{6}$")) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (!bikeNo.startsWith(prefix)) {
            throw new BusinessException(RPT_TENANT_MISMATCH);
        }
    }

    private static void requireRentalOrRequestPrefix(String value, String prefix) {
        if (!value.matches("^[0-9]{3}-.+")) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (!value.startsWith(prefix)) {
            throw new BusinessException(RPT_TENANT_MISMATCH);
        }
    }

    private static Report buildNewReport(String reportId, RegisterReportCommand command, Instant now) {
        return switch (command.getReportType()) {
            case USAGE_RETURN -> {
                if (command.getSubType() == ReportSubType.RETURN_ISSUE) {
                    yield Report.createReturnIssue(
                            reportId,
                            command.getRequestKey(),
                            command.getReporterId(),
                            Objects.requireNonNull(command.getRentalId()),
                            command.getContent(),
                            Objects.requireNonNull(command.getLocationLat()),
                            Objects.requireNonNull(command.getLocationLng()),
                            command.getLockedStationId(),
                            command.getSessionEndEvidence(),
                            now);
                }
                yield Report.createUnlockFail(
                        reportId,
                        command.getRequestKey(),
                        command.getReporterId(),
                        Objects.requireNonNull(command.getUnlockTarget()),
                        command.getRentalId(),
                        command.getRentRequestId(),
                        command.getContent(),
                        command.getLocationLat(),
                        command.getLocationLng(),
                        now);
            }
            case BREAKDOWN ->
                Report.createBreakdown(
                        reportId,
                        command.getRequestKey(),
                        command.getReporterId(),
                        Objects.requireNonNull(command.getSubType()),
                        Objects.requireNonNull(command.getBikeNo()),
                        Objects.requireNonNull(command.getContent()),
                        now);
            case LOSS -> {
                if (command.getRentalId() != null) {
                    yield Report.createLossInUse(
                            reportId,
                            command.getRequestKey(),
                            command.getReporterId(),
                            command.getRentalId(),
                            Objects.requireNonNull(command.getContent()),
                            now);
                }
                yield Report.createLossNotInUse(
                        reportId,
                        command.getRequestKey(),
                        command.getReporterId(),
                        Objects.requireNonNull(command.getBikeNo()),
                        Objects.requireNonNull(command.getContent()),
                        now);
            }
            case INQUIRY ->
                Report.createInquiry(
                        reportId,
                        command.getRequestKey(),
                        command.getReporterId(),
                        Objects.requireNonNull(command.getContent()),
                        now);
        };
    }

    private static boolean matchesRequestTarget(Report existing, RegisterReportCommand command) {
        if (existing.getReportType() != command.getReportType()
                || existing.getSubType() != command.getSubType()
                || existing.getUnlockTarget() != command.getUnlockTarget()
                || !Objects.equals(existing.getRentalId(), command.getRentalId())
                || !Objects.equals(existing.getRentRequestId(), command.getRentRequestId())) {
            return false;
        }
        if (command.getReportType() == ReportType.BREAKDOWN
                || (command.getReportType() == ReportType.LOSS && command.getRentalId() == null)) {
            return Objects.equals(existing.getBikeNo(), command.getBikeNo());
        }
        return true;
    }

    private static BusinessException mapRejectCodeToException(
            @Nullable String rejectCode, @Nullable CloseReason closeReason) {
        if ("ALREADY_PENDING".equals(rejectCode)) {
            return new BusinessException(RPT_DUPLICATE_REPORT);
        }
        if ("NOT_OWNER".equals(rejectCode)) {
            return new BusinessException(RPT_REPORTER_MISMATCH);
        }
        if ("BIKE_NOT_REGISTERED".equals(rejectCode) || closeReason == CloseReason.UNREGISTERED_BIKE) {
            return new BusinessException(RPT_BIKE_NOT_REGISTERED);
        }
        return new BusinessException(RPT_NO_REPORTABLE_RENTAL);
    }

    private static RegisterReportResult toResult(Report report, String tenantId, boolean newlyConfirmed) {
        return RegisterReportResult.builder()
                .reportId(report.getReportId())
                .tenantId(tenantId)
                .reportType(report.getReportType())
                .subType(report.getSubType())
                .status(report.getStatus())
                .intakeStatus(report.getIntakeStatus())
                .intakeResult(report.getIntakeResult())
                .theftHold(report.isTheftHold())
                .rentalId(report.getRentalId())
                .rentRequestId(report.getRentRequestId())
                .bikeNo(report.getBikeNo())
                .receivedAt(report.getReceivedAt())
                .newlyConfirmed(newlyConfirmed)
                .build();
    }

    private static String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? "" : current.getMessage();
    }

    private record Preparation(
            @Nullable RegisterReportResult completedResult,
            @Nullable Report pendingReport) {
        static Preparation completed(RegisterReportResult result) {
            return new Preparation(result, null);
        }

        static Preparation pending(Report report) {
            return new Preparation(null, report);
        }
    }

    private record Finalization(
            @Nullable RegisterReportResult result, @Nullable BusinessException rejectionError) {
        static Finalization ok(RegisterReportResult result) {
            return new Finalization(result, null);
        }

        static Finalization rejected(BusinessException error) {
            return new Finalization(null, error);
        }
    }
}
