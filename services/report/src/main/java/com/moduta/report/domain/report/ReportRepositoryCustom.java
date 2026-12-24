package com.moduta.report.domain.report;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** F-RPT-01·04 조건부 갱신, 자전거 잠금, 시민 본인 신고 조회 쿼리 확장. */
public interface ReportRepositoryCustom {

    void acquireBikeLock(String bikeNo);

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
}
