package com.moduta.report.application.decision;

import static com.moduta.report.domain.report.ReportErrorCode.RPT_DECISION_ALREADY_ACCEPTED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_DECISION_IN_PROGRESS;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_DECISION_NOT_ALLOWED;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_INVALID_INPUT;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_REPORT_NOT_FOUND;
import static com.moduta.report.domain.report.ReportErrorCode.RPT_VERSION_CONFLICT;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.report.application.decision.dto.DecideReportCommand;
import com.moduta.report.application.decision.dto.DecideReportResult;
import com.moduta.report.application.port.RentalPort;
import com.moduta.report.application.port.RentalPort.DecisionOutcomeKind;
import com.moduta.report.application.port.RentalPort.RentalDecisionOutcome;
import com.moduta.report.application.port.ReportEventPort;
import com.moduta.report.application.report.ReportAccessGuard;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReplyChangeKind;
import com.moduta.report.domain.report.Report;
import com.moduta.report.domain.report.ReportDecision;
import com.moduta.report.domain.report.ReportDecisionRepository;
import com.moduta.report.domain.report.ReportReply;
import com.moduta.report.domain.report.ReportReplyRepository;
import com.moduta.report.domain.report.ReportRepository;
import com.moduta.report.domain.report.ReportRepositoryCustom.ReportDecisionApplyRow;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import com.moduta.report.domain.report.SiteResult;
import com.moduta.report.domain.report.UnlockTarget;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** F-RPT-03 신고 확인 · 처리 결정. */
@Component
@RequiredArgsConstructor
public class DecideReport {

    private static final int MEMO_MAX_LENGTH = 300;
    private static final int REPLY_MAX_LENGTH = 500;
    private static final int ID_MAX_LENGTH = 40;

    private final ReportAccessGuard accessGuard;
    private final ReportRepository reportRepository;
    private final ReportDecisionRepository decisionRepository;
    private final ReportReplyRepository replyRepository;
    private final RentalPort rentalPort;
    private final ReportEventPort reportEventPort;
    private final BusinessNumbers businessNumbers;
    private final Clock clock;
    private final TransactionTemplate transactionTemplate;

    public DecideReportResult execute(DecideReportCommand command) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ValidatedInput input = validateInput(command, now);

        // 트랜잭션 1: 권한 확인, 기존 PENDING 확인 또는 새 결정 선점
        Preparation prep = prepareInTransaction(command, input);
        if (prep.immediateResult() != null) {
            return prep.immediateResult();
        }

        Report targetReport = Objects.requireNonNull(prep.report());
        ReportDecision pending = Objects.requireNonNull(prep.pendingDecision());

        // 트랜잭션 밖: 지역 rental 동기 호출 (무응답 시 같은 결정 이력 번호로 1회 즉시 재확인)
        RentalCallResult callResult = callRentalWithImmediateRetry(targetReport, pending, prep.existingPendingCheck());

        // 트랜잭션 2: 결과 확정 및 필요 시 EV-RPT-02 발행 (기존 PENDING 확인이었다면 커밋 후 예외)
        Finalization finalized = finalizeInTransaction(
                targetReport, pending, callResult.outcome(), callResult.checkDelta(), prep.existingPendingCheck());
        if (finalized.error() != null) {
            throw finalized.error();
        }
        return Objects.requireNonNull(finalized.result());
    }

    private Preparation prepareInTransaction(DecideReportCommand command, ValidatedInput input) {
        try {
            Preparation result = transactionTemplate.execute(status -> doPrepare(command, input));
            return Objects.requireNonNull(result);
        } catch (DataIntegrityViolationException e) {
            if (rootMessage(e).contains("uq_decision_live")) {
                // 두 pod에서 동시에 결정 선점을 시도한 경우: 기존 진행 중/수락 상태를 구분해 안내한다.
                BusinessException conflict = transactionTemplate.execute(status -> {
                    Optional<ReportDecision> livePending =
                            decisionRepository.findByReportIdAndStatus(command.getReportId(), DecisionStatus.PENDING);
                    if (livePending.isPresent()) {
                        return new BusinessException(RPT_DECISION_IN_PROGRESS);
                    }
                    return new BusinessException(RPT_DECISION_ALREADY_ACCEPTED);
                });
                throw Objects.requireNonNull(conflict);
            }
            throw e;
        }
    }

    private Preparation doPrepare(DecideReportCommand command, ValidatedInput input) {
        accessGuard.checkAdminAccess(command.getScope(), command.getActorRole(), command.getActorTenantId());

        // 행 잠금으로 동시 답변 수정·일괄 종료·중복 결정 선점과의 경합을 막는다.
        reportRepository.lockReportForUpdate(command.getReportId());

        Report report = reportRepository
                .findById(command.getReportId())
                .filter(found -> found.getIntakeStatus() == IntakeStatus.CONFIRMED)
                .orElseThrow(() -> new BusinessException(RPT_REPORT_NOT_FOUND));

        Optional<ReportDecision> existingPending =
                decisionRepository.findByReportIdAndStatus(report.getReportId(), DecisionStatus.PENDING);
        if (existingPending.isPresent()) {
            return Preparation.existingPending(report, existingPending.get());
        }

        if (report.getFinalDecision() != null) {
            throw new BusinessException(RPT_DECISION_ALREADY_ACCEPTED);
        }
        if (report.getStatus() != ReportStatus.RECEIVED) {
            throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
        }

        validateReportCompatibility(report, command, input);
        report.verifyVersion(command.getVersion());

        HandlingMethod effectiveMethod = resolveEffectiveHandlingMethod(report, command);
        boolean callsRental = effectiveMethod != null
                || command.getSiteResult() == SiteResult.NOT_FOUND
                || command.getSiteResult() == SiteResult.RELOCATED;

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        String decisionId = businessNumbers.next();

        if (!callsRental) {
            ReportStatus nextStatus = command.getDecision() == DecisionKind.RECOVERY_NEEDED
                    ? ReportStatus.IN_PROGRESS
                    : ReportStatus.CLOSED;
            CloseReason closeReason = nextStatus == ReportStatus.CLOSED ? CloseReason.ADMIN : null;
            Instant closedAt = nextStatus == ReportStatus.CLOSED ? now : null;

            ReportDecision decision = ReportDecision.createImmediate(
                    decisionId,
                    report.getReportId(),
                    command.getDecision(),
                    command.getSiteResult(),
                    input.siteCheckedAt(),
                    input.memo(),
                    input.publicReply(),
                    command.getActorId(),
                    command.getActorRole(),
                    command.getRequestId(),
                    now,
                    report.getStatus(),
                    nextStatus);
            decisionRepository.saveAndFlush(decision);

            ReportDecisionApplyRow applied = reportRepository
                    .applyImmediateDecisionIfReceived(
                            report.getReportId(),
                            command.getVersion(),
                            command.getDecision(),
                            nextStatus,
                            closeReason,
                            closedAt,
                            input.publicReply(),
                            now)
                    .orElseThrow(() -> new BusinessException(RPT_VERSION_CONFLICT));

            if (applied.replyChanged() && input.publicReply() != null) {
                recordReplyAndPublish(
                        report.getReportId(),
                        report.getReporterId(),
                        report.getReportType(),
                        applied.replySeq(),
                        input.publicReply(),
                        decisionId,
                        command.getActorId(),
                        command.getActorRole(),
                        command.getRequestId(),
                        applied.status(),
                        now);
            }

            return Preparation.immediateDone(DecideReportResult.builder()
                    .reportId(report.getReportId())
                    .status(applied.status())
                    .version(applied.version())
                    .finalDecision(command.getDecision())
                    .decisionId(decisionId)
                    .decisionStatus(DecisionStatus.ACCEPTED)
                    .rentalResult(null)
                    .rejectCode(null)
                    .resultDetail(null)
                    .publicReply(applied.publicReply())
                    .repliedAt(applied.repliedAt())
                    .decidedAt(now)
                    .build());
        }

        ReportDecision pending = ReportDecision.createPendingForRental(
                decisionId,
                report.getReportId(),
                command.getDecision(),
                effectiveMethod,
                input.returnStationId(),
                command.getSiteResult(),
                input.siteCheckedAt(),
                input.siteStationId(),
                input.memo(),
                input.publicReply(),
                command.getActorId(),
                command.getActorRole(),
                command.getRequestId(),
                now,
                report.getStatus());
        decisionRepository.saveAndFlush(pending);

        if (command.getDecision() == DecisionKind.CORRECTION) {
            int claimed = reportRepository.claimReportForCorrectionPending(report.getReportId(), command.getVersion());
            if (claimed == 0) {
                throw new BusinessException(RPT_VERSION_CONFLICT);
            }
        }
        return Preparation.newPending(report, pending);
    }

    private RentalCallResult callRentalWithImmediateRetry(
            Report report, ReportDecision pending, boolean existingPendingCheck) {
        int recheckCount = existingPendingCheck ? 1 : 0;
        RentalDecisionOutcome first = callRentalOnce(report, pending);
        if (first.kind() == DecisionOutcomeKind.UNAVAILABLE) {
            recheckCount++;
            return new RentalCallResult(callRentalOnce(report, pending), recheckCount);
        }
        return new RentalCallResult(first, recheckCount);
    }

    private RentalDecisionOutcome callRentalOnce(Report report, ReportDecision pending) {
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

    private Finalization finalizeInTransaction(
            Report reportSnapshot,
            ReportDecision pending,
            RentalDecisionOutcome outcome,
            int checkDelta,
            boolean existingPendingCheck) {
        String reportId = reportSnapshot.getReportId();
        String decisionId = pending.getDecisionId();

        Finalization result = transactionTemplate.execute(status -> {
            Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

            if (outcome.kind() == DecisionOutcomeKind.UNAVAILABLE) {
                decisionRepository.incrementCheckCountIfPending(decisionId, checkDelta);
                if (existingPendingCheck) {
                    return Finalization.error(new BusinessException(RPT_DECISION_IN_PROGRESS));
                }
                Report refreshed = reportRepository.findById(reportId).orElseThrow();
                ReportDecision refreshedDecision =
                        decisionRepository.findById(decisionId).orElseThrow();
                return Finalization.ok(toResult(refreshed, refreshedDecision));
            }

            if (outcome.kind() == DecisionOutcomeKind.ACCEPTED) {
                // 행 잠금으로 동시 공개 답변 저장(PUT /reply)과 prev_reply_seq 읽기를 직렬화한다.
                reportRepository.lockReportForUpdate(reportId);
                String rentalResult = Objects.requireNonNull(outcome.rentalResult());
                int won = decisionRepository.acceptDecisionIfPending(
                        decisionId, rentalResult, outcome.resultDetail(), ReportStatus.CLOSED, checkDelta, now);
                if (won == 1) {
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
                            recordReplyAndPublish(
                                    reportId,
                                    reportSnapshot.getReporterId(),
                                    reportSnapshot.getReportType(),
                                    applied.replySeq(),
                                    pending.getPublicReply(),
                                    decisionId,
                                    pending.getActorId(),
                                    pending.getActorRole(),
                                    pending.getRequestId(),
                                    applied.status(),
                                    now);
                        }
                    }
                }
                if (existingPendingCheck) {
                    return Finalization.error(new BusinessException(RPT_DECISION_ALREADY_ACCEPTED));
                }
                Report refreshed = reportRepository.findById(reportId).orElseThrow();
                ReportDecision refreshedDecision =
                        decisionRepository.findById(decisionId).orElseThrow();
                return Finalization.ok(toResult(refreshed, refreshedDecision));
            }

            // REJECTED: 거절 결과를 기록하고 보정 대기(IN_PROGRESS)였으면 접수(RECEIVED)로 되돌린다(D-RPT-21).
            String rentalResult = outcome.rentalResult() != null ? outcome.rentalResult() : "REJECTED";
            String rejectCode = outcome.rejectCode() != null ? outcome.rejectCode() : "REJECTED";
            int won = decisionRepository.rejectDecisionIfPending(
                    decisionId, rentalResult, rejectCode, outcome.resultDetail(), checkDelta, now);
            if (won == 1 && pending.getDecision() == DecisionKind.CORRECTION) {
                reportRepository.revertCorrectionPendingIfUnresolved(reportId);
            }
            if (existingPendingCheck) {
                return Finalization.error(new BusinessException(RPT_VERSION_CONFLICT));
            }
            Report refreshed = reportRepository.findById(reportId).orElseThrow();
            ReportDecision refreshedDecision =
                    decisionRepository.findById(decisionId).orElseThrow();
            return Finalization.ok(toResult(refreshed, refreshedDecision));
        });
        return Objects.requireNonNull(result);
    }

    private void recordReplyAndPublish(
            String reportId,
            String reporterId,
            ReportType reportType,
            int replySeq,
            String replyText,
            String decisionId,
            String actorId,
            com.moduta.common.core.user.UserRole actorRole,
            String requestId,
            ReportStatus statusAtReply,
            Instant repliedAt) {
        ReplyChangeKind changeKind = replySeq == 1 ? ReplyChangeKind.NEW : ReplyChangeKind.EDIT;
        UUID eventId =
                reportEventPort.publishReplyAlert(reportId, reporterId, reportType, replySeq, changeKind, repliedAt);
        replyRepository.save(ReportReply.create(
                reportId,
                replySeq,
                replyText,
                decisionId,
                actorId,
                actorRole,
                requestId,
                statusAtReply,
                repliedAt,
                eventId));
    }

    private static ValidatedInput validateInput(DecideReportCommand command, Instant now) {
        if (command.getVersion() < 1) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        DecisionKind decision = command.getDecision();
        HandlingMethod method = command.getHandlingMethod();
        SiteResult siteResult = command.getSiteResult();

        if (decision == DecisionKind.CORRECTION) {
            if (method == null || method == HandlingMethod.CLOSE_ONLY) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
        } else if (method != null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        String returnStationId = normalizeOptionalId(command.getReturnStationId());
        if (method == HandlingMethod.RETURN_CORRECTION) {
            if (returnStationId == null) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
        } else if (returnStationId != null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        if ((decision == DecisionKind.SITE_CHECK) != (siteResult != null)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        String siteStationId = normalizeOptionalId(command.getSiteStationId());
        if (siteResult == SiteResult.RELOCATED) {
            if (siteStationId == null) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
        } else if (siteStationId != null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        Instant siteCheckedAt = command.getSiteCheckedAt() == null
                ? null
                : command.getSiteCheckedAt().truncatedTo(ChronoUnit.MICROS);
        boolean siteCheckedAtAllowed =
                decision == DecisionKind.SITE_CHECK || method == HandlingMethod.RETURN_CORRECTION;
        if (siteCheckedAt != null && !siteCheckedAtAllowed) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if ((siteResult == SiteResult.NOT_FOUND || siteResult == SiteResult.RELOCATED) && siteCheckedAt == null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        if (siteCheckedAt != null && siteCheckedAt.isAfter(now)) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        String memo = null;
        if (command.getMemo() != null) {
            String trimmed = command.getMemo().strip();
            if (trimmed.length() > MEMO_MAX_LENGTH) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
            if (!trimmed.isEmpty()) {
                memo = trimmed;
            }
        }

        String publicReply = null;
        if (command.getPublicReply() != null) {
            String trimmed = command.getPublicReply().strip();
            if (trimmed.isEmpty() || trimmed.length() > REPLY_MAX_LENGTH) {
                throw new BusinessException(RPT_INVALID_INPUT);
            }
            publicReply = trimmed;
        }
        if ((decision == DecisionKind.ANSWERED || decision == DecisionKind.NO_ISSUE) && publicReply == null) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }

        return new ValidatedInput(returnStationId, siteCheckedAt, siteStationId, memo, publicReply);
    }

    private static void validateReportCompatibility(Report report, DecideReportCommand command, ValidatedInput input) {
        if (!report.isDecisionAllowed(command.getDecision())) {
            throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
        }
        if (command.getDecision() == DecisionKind.CORRECTION) {
            HandlingMethod method = Objects.requireNonNull(command.getHandlingMethod());
            if (report.getSubType() == ReportSubType.RETURN_ISSUE) {
                if (method != HandlingMethod.RETURN_CORRECTION) {
                    throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
                }
            } else if (report.getSubType() == ReportSubType.UNLOCK_FAIL) {
                if (report.getUnlockTarget() == UnlockTarget.RENT_REQUEST) {
                    if (method != HandlingMethod.END_NO_CHARGE && method != HandlingMethod.RETURN_CORRECTION) {
                        throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
                    }
                } else if (report.getUnlockTarget() == UnlockTarget.TEMP_LOCK) {
                    if (method != HandlingMethod.END_AND_INSPECT && method != HandlingMethod.RETURN_CORRECTION) {
                        throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
                    }
                    // D-RPT-25: 임시잠금 해제 실패 신고의 반납 보정에는 현장 확인 시각이 필수다.
                    if (method == HandlingMethod.RETURN_CORRECTION && input.siteCheckedAt() == null) {
                        throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
                    }
                }
            }
        }
        if (command.getDecision() == DecisionKind.SITE_CHECK
                && (command.getSiteResult() == SiteResult.NOT_FOUND || command.getSiteResult() == SiteResult.RELOCATED)
                && report.getBikeNo() == null) {
            throw new BusinessException(RPT_DECISION_NOT_ALLOWED);
        }
    }

    private static @Nullable HandlingMethod resolveEffectiveHandlingMethod(Report report, DecideReportCommand command) {
        if (report.getReportType() == ReportType.USAGE_RETURN && command.getDecision() == DecisionKind.NO_ISSUE) {
            return HandlingMethod.CLOSE_ONLY;
        }
        return command.getHandlingMethod();
    }

    private static @Nullable String normalizeOptionalId(@Nullable String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.strip();
        if (trimmed.isEmpty() || trimmed.length() > ID_MAX_LENGTH) {
            throw new BusinessException(RPT_INVALID_INPUT);
        }
        return trimmed;
    }

    private static DecideReportResult toResult(Report report, ReportDecision decision) {
        return DecideReportResult.builder()
                .reportId(report.getReportId())
                .status(report.getStatus())
                .version(report.getVersion())
                .finalDecision(report.getFinalDecision())
                .decisionId(decision.getDecisionId())
                .decisionStatus(decision.getStatus())
                .rentalResult(decision.getRentalResult())
                .rejectCode(decision.getRejectCode())
                .resultDetail(decision.getResultDetail())
                .publicReply(report.getPublicReply())
                .repliedAt(report.getRepliedAt())
                .decidedAt(decision.getDecidedAt())
                .build();
    }

    private static String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null) {
            current = current.getCause();
        }
        return current.getMessage() == null ? "" : current.getMessage();
    }

    private record ValidatedInput(
            @Nullable String returnStationId,
            @Nullable Instant siteCheckedAt,
            @Nullable String siteStationId,
            @Nullable String memo,
            @Nullable String publicReply) {}

    private record Preparation(
            @Nullable DecideReportResult immediateResult,
            @Nullable Report report,
            @Nullable ReportDecision pendingDecision,
            boolean existingPendingCheck) {

        static Preparation immediateDone(DecideReportResult result) {
            return new Preparation(result, null, null, false);
        }

        static Preparation newPending(Report report, ReportDecision pending) {
            return new Preparation(null, report, pending, false);
        }

        static Preparation existingPending(Report report, ReportDecision pending) {
            return new Preparation(null, report, pending, true);
        }
    }

    private record RentalCallResult(RentalDecisionOutcome outcome, int checkDelta) {}

    private record Finalization(
            @Nullable DecideReportResult result, @Nullable BusinessException error) {

        static Finalization ok(DecideReportResult result) {
            return new Finalization(result, null);
        }

        static Finalization error(BusinessException error) {
            return new Finalization(null, error);
        }
    }
}
