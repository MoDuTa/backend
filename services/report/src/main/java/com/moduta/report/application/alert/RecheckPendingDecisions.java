package com.moduta.report.application.alert;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.DecisionOutcomeKind;
import com.moduta.report.application.port.RentalPort.RentalDecisionOutcome;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportDecision;
import com.moduta.report.domain.report.ReportDecisionRepository;
import com.moduta.report.domain.report.ReportReply;
import com.moduta.report.domain.report.ReportReplyRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.ReportDecisionApplyRow;
import com.moduta.report.domain.report.ReportStatus;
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

/** F-RPT-09·D-RPT-20·21·25·26 저장 후 10분이 지난 확인 중(PENDING) 결정의 무인 재확인. */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecheckPendingDecisions {

    private final ReportRepository reportRepository;
    private final ReportDecisionRepository decisionRepository;
    private final ReportReplyRepository replyRepository;
    private final RentalPort rentalPort;
    private final ReportEventPort reportEventPort;
    private final DatabaseTime databaseTime;
    private final TransactionTemplate transactionTemplate;

    public int execute() {
        Instant cutoff = databaseTime.now().truncatedTo(ChronoUnit.MICROS).minus(RecheckPendingIntakes.RECHECK_AGE);
        List<String> pendingDecisionIds = decisionRepository.findPendingDecisionIdsOlderThan(cutoff);

        int resolved = 0;
        for (String decisionId : pendingDecisionIds) {
            try {
                if (recheckOne(decisionId)) {
                    resolved++;
                }
            } catch (RuntimeException e) {
                log.warn("확인 중 결정 무인 재확인 실패 decisionId={}", decisionId, e);
            }
        }
        return resolved;
    }

    private boolean recheckOne(String decisionId) {
        ReportDecision pending = decisionRepository
                .findById(decisionId)
                .filter(decision -> decision.getStatus() == DecisionStatus.PENDING)
                .orElse(null);
        if (pending == null) {
            return false;
        }
        Report report = reportRepository.findById(pending.getReportId()).orElse(null);
        if (report == null) {
            return false;
        }

        // 트랜잭션 밖에서 저장된 결정 이력 번호와 값으로 rental 재확인
        RentalDecisionOutcome outcome = callRental(report, pending);

        Boolean changed = transactionTemplate.execute(status -> finalizeInTransaction(report, pending, outcome));
        return Boolean.TRUE.equals(changed);
    }

    private RentalDecisionOutcome callRental(Report report, ReportDecision pending) {
        if (pending.getHandlingMethod() != null) {
            return rentalPort.resolveUserReport(
                    report.getReportId(),
                    pending.getDecisionId(),
                    pending.getHandlingMethod(),
                    pending.getReturnStationId(),
                    pending.getSiteCheckedAt(),
                    pending.getActorId());
        }
        return rentalPort.submitSiteCheck(
                Objects.requireNonNull(report.getBikeNo()),
                report.getReportId(),
                pending.getDecisionId(),
                Objects.requireNonNull(pending.getSiteResult()),
                Objects.requireNonNull(pending.getSiteCheckedAt()),
                pending.getSiteStationId());
    }

    private boolean finalizeInTransaction(
            Report reportSnapshot, ReportDecision pending, RentalDecisionOutcome outcome) {
        String reportId = reportSnapshot.getReportId();
        String decisionId = pending.getDecisionId();
        Instant now = databaseTime.now().truncatedTo(ChronoUnit.MICROS);

        if (outcome.kind() == DecisionOutcomeKind.UNAVAILABLE) {
            decisionRepository.incrementCheckCountIfPending(decisionId, 1);
            return false;
        }

        if (outcome.kind() == DecisionOutcomeKind.ACCEPTED) {
            reportRepository.lockReportForUpdate(reportId);
            String rentalResult = Objects.requireNonNull(outcome.rentalResult());
            int won = decisionRepository.acceptDecisionIfPending(
                    decisionId, rentalResult, outcome.resultDetail(), ReportStatus.CLOSED, 1, now);
            if (won != 1) {
                return false;
            }
            boolean releaseTheftHold = pending.getHandlingMethod() != null;
            Optional<ReportDecisionApplyRow> appliedOpt = reportRepository.applyAcceptedRentalDecision(
                    reportId,
                    pending.getDecision(),
                    releaseTheftHold,
                    pending.getPublicReply(),
                    pending.getDecidedAt(),
                    now);
            if (appliedOpt.isPresent()) {
                ReportDecisionApplyRow applied = appliedOpt.get();
                if (applied.replyChanged() && pending.getPublicReply() != null) {
                    ReplyChangeKind changeKind = applied.replySeq() == 1 ? ReplyChangeKind.NEW : ReplyChangeKind.EDIT;
                    UUID eventId = reportEventPort.publishReplyAlert(
                            reportId,
                            reportSnapshot.getReporterId(),
                            reportSnapshot.getReportType(),
                            applied.replySeq(),
                            changeKind,
                            now);
                    replyRepository.save(ReportReply.create(
                            reportId,
                            applied.replySeq(),
                            pending.getPublicReply(),
                            decisionId,
                            pending.getActorId(),
                            pending.getActorRole(),
                            pending.getRequestId(),
                            applied.status(),
                            now,
                            eventId));
                }
            }
            return true;
        }

        String rentalResult = outcome.rentalResult() != null ? outcome.rentalResult() : "REJECTED";
        String rejectCode = outcome.rejectCode() != null ? outcome.rejectCode() : "REJECTED";
        int won = decisionRepository.rejectDecisionIfPending(
                decisionId, rentalResult, rejectCode, outcome.resultDetail(), 1, now);
        if (won != 1) {
            return false;
        }
        if (pending.getDecision() == DecisionKind.CORRECTION) {
            reportRepository.revertCorrectionPendingIfUnresolved(reportId);
        }
        return true;
    }
}
