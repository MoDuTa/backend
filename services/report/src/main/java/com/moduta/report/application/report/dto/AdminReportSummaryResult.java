package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 목록 항목. */
@Getter
@Builder
public class AdminReportSummaryResult {

    private final String reportId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable String bikeNo;
    private final ReportStatus status;
    private final @Nullable DecisionKind finalDecision;
    private final boolean hasReply;
    private final Instant receivedAt;
    private final long elapsedMinutes;
    private final boolean longPending;
}
