package com.moduta.report.application.alert;

import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.RentalIntakeOutcome;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.closure.ClosureCause;
import com.moduta.report.domain.closure.ClosureEvent;
import com.moduta.report.domain.closure.ClosureEventRepository;
import com.moduta.report.domain.copy.TenantSnapshot;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.NoticeChannel;
import com.moduta.report.domain.report.NoticeType;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportNoticeRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-09·D-RPT-20 저장 후 10분이 지난 접수 확인 중(PENDING) 신고의 무인 재확인. */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecheckPendingIntakes {

    static final Duration RECHECK_AGE = Duration.ofMinutes(10);

    private final ReportRepository reportRepository;
    private final ReportNoticeRepository noticeRepository;
    private final ClosureEventRepository closureEventRepository;
    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final RentalPort rentalPort;
    private final ReportEventPort reportEventPort;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public int execute() {
        Instant cutoff = clock.instant().truncatedTo(ChronoUnit.MICROS).minus(RECHECK_AGE);
        List<String> pendingIds = reportRepository.findPendingIntakeReportIdsOlderThan(cutoff);

        int resolved = 0;
        for (String reportId : pendingIds) {
            try {
                if (recheckOne(reportId)) {
                    resolved++;
                }
            } catch (RuntimeException e) {
                log.warn("접수 확인 중 신고 무인 재확인 실패 reportId={}", reportId, e);
            }
        }
        return resolved;
    }

    private boolean recheckOne(String reportId) {
        Report pending = reportRepository
                .findById(reportId)
                .filter(report -> report.getIntakeStatus() == IntakeStatus.PENDING)
                .orElse(null);
        if (pending == null) {
            return false;
        }

        // 트랜잭션 밖에서 같은 신고 번호로 rental에 재확인
        RentalIntakeOutcome outcome = callRental(pending);
        if (outcome.kind() == RentalPort.Kind.UNAVAILABLE) {
            return false;
        }

        Boolean changed = transactionTemplate.execute(status -> finalizeInTransaction(pending, outcome));
        return Boolean.TRUE.equals(changed);
    }

    private RentalIntakeOutcome callRental(Report pending) {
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
            case INQUIRY -> throw new IllegalStateException("기타 문의는 PENDING 상태가 될 수 없습니다");
        };
    }

    private boolean finalizeInTransaction(Report pending, RentalIntakeOutcome outcome) {
        String reportId = pending.getReportId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        if (outcome.kind() == RentalPort.Kind.CONFIRMED) {
            String bikeNo = outcome.bikeNo() != null ? outcome.bikeNo() : pending.getBikeNo();
            if (bikeNo != null) {
                reportRepository.acquireBikeLock(bikeNo);
            }
            int updated = reportRepository.confirmIntakeIfPending(
                    reportId, outcome.result(), outcome.bikeNo(), outcome.ridingAtReport(), outcome.theftHold(), now);
            if (updated != 1) {
                return false;
            }
            Report refreshed = reportRepository.findById(reportId).orElseThrow();
            boolean tenantEnded = tenantSnapshotRepository
                    .findSingleton()
                    .map(TenantSnapshot::isEnded)
                    .orElse(false);
            UUID newReportEventId = reportEventPort.publishNewReportAlert(
                    refreshed.getReportId(),
                    refreshed.getReportType(),
                    refreshed.getSubType(),
                    refreshed.isRidingAtReport(),
                    refreshed.isLossInUse(),
                    tenantEnded,
                    refreshed.getReceivedAt());
            noticeRepository.insertIfAbsent(reportId, NoticeType.NEW_REPORT, now, newReportEventId, null, null, null);
            closeIfAlreadyCoveredByClosureEvent(refreshed, now);
            return true;
        }

        String rejectCode = outcome.rejectCode() != null ? outcome.rejectCode() : "REJECTED";
        CloseReason closeReason =
                ("BIKE_NOT_REGISTERED".equals(rejectCode) && pending.getReportType() == ReportType.BREAKDOWN)
                        ? CloseReason.UNREGISTERED_BIKE
                        : CloseReason.INTAKE_REJECTED;
        Optional<Boolean> rejectedPendingGuided = reportRepository.rejectIntakeIfPending(
                reportId, outcome.result(), rejectCode, outcome.bikeNo(), closeReason, now);
        if (rejectedPendingGuided.isEmpty()) {
            return false;
        }
        if (rejectedPendingGuided.get() && closeReason == CloseReason.UNREGISTERED_BIKE) {
            String bikeNo = Objects.requireNonNull(pending.getBikeNo());
            UUID closeEventId = reportEventPort.publishCloseNotice(
                    reportId,
                    pending.getReporterId(),
                    pending.getReportType(),
                    bikeNo,
                    CloseReason.UNREGISTERED_BIKE,
                    NoticeChannel.INBOX_PUSH,
                    now);
            noticeRepository.insertIfAbsent(
                    reportId,
                    NoticeType.CLOSE_NOTICE,
                    now,
                    closeEventId,
                    null,
                    CloseReason.UNREGISTERED_BIKE,
                    NoticeChannel.INBOX_PUSH);
        }
        return true;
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
                UUID closeEventId = reportEventPort.publishCloseNotice(
                        report.getReportId(),
                        report.getReporterId(),
                        report.getReportType(),
                        bikeNo,
                        reason,
                        NoticeChannel.INBOX,
                        event.getBasisAt());
                noticeRepository.insertIfAbsent(
                        report.getReportId(),
                        NoticeType.CLOSE_NOTICE,
                        now,
                        closeEventId,
                        null,
                        reason,
                        NoticeChannel.INBOX);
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
}
