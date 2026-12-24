package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-04 내 신고 목록 항목. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MyReportSummaryResult {

    private final String reportId;
    private final String tenantId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable String bikeNo;
    private final ReportStatus status;
    private final IntakeStatus intakeStatus;
    private final boolean correctionPending;
    private final @Nullable CloseReason closeReason;
    private final boolean hasReply;
    private final Instant receivedAt;
}
