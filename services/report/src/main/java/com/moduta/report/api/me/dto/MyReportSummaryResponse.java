package com.moduta.report.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-02 내 신고 목록 항목 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MyReportSummaryResponse {

    private final String reportId;
    private final String tenantId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable String bikeNo;
    private final ReportStatus status;
    private final IntakeStatus intakeStatus;

    @JsonProperty("isCorrectionPending")
    private final boolean correctionPending;

    private final @Nullable CloseReason closeReason;
    private final boolean hasReply;
    private final OffsetDateTime receivedAt;
}
