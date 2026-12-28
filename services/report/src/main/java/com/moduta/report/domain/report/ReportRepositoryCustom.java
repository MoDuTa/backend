package com.moduta.report.domain.report;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-RPT-01~05 조건부 갱신, 자전거 잠금, 시민·관리자 신고 조회 및 집계 쿼리 확장. */
public interface ReportRepositoryCustom {

    void acquireBikeLock(String bikeNo);

    void lockReportForUpdate(String reportId);

    int confirmIntakeIfPending(
            String reportId,
            @Nullable String intakeResult,
            @Nullable String resolvedBikeNo,
            boolean ridingAtReport,
            boolean theftHold,
            Instant resolvedAt);

    Optional<Boolean> rejectIntakeIfPending(
            String reportId,
            @Nullable String intakeResult,
            String rejectCode,
            @Nullable String resolvedBikeNo,
            CloseReason closeReason,
            Instant resolvedAt);

    int markPendingGuidedIfPending(String reportId);

    List<MyReportSummaryRow> findMyReports(
            String reporterId,
            @Nullable ReportStatus status,
            @Nullable ReportType reportType,
            @Nullable Instant cursorReceivedAt,
            @Nullable String cursorReportId,
            int limit);

    Optional<MyReportDetailRow> findMyReportDetail(String reporterId, String reportId);

    List<AdminReportSummaryRow> findAdminReports(
            @Nullable ReportStatus status,
            @Nullable ReportType reportType,
            @Nullable Instant receivedFromInclusive,
            @Nullable Instant receivedToExclusive,
            @Nullable String bikeNo,
            @Nullable Instant longPendingCutoff,
            @Nullable Instant cursorReceivedAt,
            @Nullable String cursorReportId,
            int limit);

    Optional<AdminReportDetailRow> findAdminReportDetail(String reportId);

    UnprocessedSummaryRow countUnprocessedSummary(Instant longPendingCutoff);

    int claimReportForPendingDecision(String reportId, long expectedVersion, boolean markInProgress);

    int revertCorrectionPendingIfUnresolved(String reportId);

    Optional<ReportDecisionApplyRow> applyImmediateDecisionIfReceived(
            String reportId,
            long expectedVersion,
            DecisionKind finalDecision,
            ReportStatus nextStatus,
            @Nullable CloseReason closeReason,
            @Nullable Instant closedAt,
            @Nullable String publicReply,
            Instant decidedAt);

    Optional<ReportDecisionApplyRow> applyAcceptedRentalDecision(
            String reportId,
            DecisionKind finalDecision,
            boolean releaseTheftHold,
            @Nullable String publicReply,
            Instant decisionDecidedAt,
            Instant decidedAt);

    Optional<ReplyUpdateRow> updateReplyIfVersionMatches(
            String reportId, long expectedVersion, String publicReply, Instant repliedAt, boolean openOnly);

    List<RecoveryTargetRow> findRecoveryTargets(@Nullable String cursorReportId, int limit);

    List<ClosedReportRow> closeOpenReportsByEvent(
            String bikeNo,
            List<ReportType> targetTypes,
            Instant basisAt,
            boolean inclusiveBasisAt,
            CloseReason closeReason,
            long closureEventId);

    List<TheftHoldRealertCandidateRow> findTheftHoldRealertCandidates(Instant cutoff24h);

    List<String> findPendingIntakeReportIdsOlderThan(Instant cutoff10m);

    CleanupCountsRow countCleanupCounts();

    record MyReportSummaryRow(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            @Nullable String bikeNo,
            ReportStatus status,
            IntakeStatus intakeStatus,
            boolean correctionPending,
            @Nullable CloseReason closeReason,
            boolean hasReply,
            Instant receivedAt) {}

    record MyReportDetailRow(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            @Nullable String bikeNo,
            ReportStatus status,
            IntakeStatus intakeStatus,
            boolean correctionPending,
            @Nullable CloseReason closeReason,
            boolean hasReply,
            Instant receivedAt,
            @Nullable String content,
            @Nullable BigDecimal locationLat,
            @Nullable BigDecimal locationLng,
            @Nullable String rentalId,
            @Nullable String publicReply,
            @Nullable Instant repliedAt) {}

    record AdminReportSummaryRow(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            @Nullable String bikeNo,
            ReportStatus status,
            @Nullable DecisionKind finalDecision,
            boolean hasReply,
            Instant receivedAt,
            @Nullable Instant closedAt) {}

    record AdminReportDetailRow(
            String reportId,
            ReportType reportType,
            @Nullable ReportSubType subType,
            @Nullable String bikeNo,
            ReportStatus status,
            @Nullable DecisionKind finalDecision,
            boolean hasReply,
            Instant receivedAt,
            long version,
            String reporterId,
            boolean ridingAtReport,
            boolean lossInUse,
            @Nullable String content,
            @Nullable BigDecimal locationLat,
            @Nullable BigDecimal locationLng,
            @Nullable String lockedStationId,
            @Nullable String rentalId,
            @Nullable String rentRequestId,
            @Nullable UnlockTarget unlockTarget,
            @Nullable String intakeResult,
            boolean theftHold,
            @Nullable Instant holdReleasedAt,
            @Nullable String publicReply,
            @Nullable Instant repliedAt,
            @Nullable CloseReason closeReason,
            @Nullable Instant closedAt,
            @Nullable String closureCenterId) {}

    record UnprocessedSummaryRow(long receivedCount, long inProgressCount, long longPendingCount) {}

    record ReportDecisionApplyRow(
            ReportStatus status,
            long version,
            @Nullable String publicReply,
            @Nullable Instant repliedAt,
            int replySeq,
            boolean replyChanged) {}

    record ReplyUpdateRow(ReportStatus status, long version, String publicReply, Instant repliedAt, int replySeq) {}

    record RecoveryTargetRow(
            String reportId,
            String bikeNo,
            ReportType reportType,
            @Nullable ReportSubType subType,
            String content,
            Instant receivedAt) {}

    record ClosedReportRow(String reportId, String reporterId, ReportType reportType, String bikeNo) {}

    record TheftHoldRealertCandidateRow(String reportId, Instant receivedAt) {}

    record CleanupCountsRow(long openReportCount, long pendingIntakeCount) {}
}
