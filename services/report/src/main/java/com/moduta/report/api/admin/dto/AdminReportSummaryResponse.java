package com.moduta.report.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-04·08 관리자·중앙 MASTER 신고 목록 항목 응답. */
@Getter
@Builder
public class AdminReportSummaryResponse {

    private final String reportId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable String bikeNo;
    private final ReportStatus status;
    private final @Nullable DecisionKind finalDecision;
    private final boolean hasReply;
    private final OffsetDateTime receivedAt;
    private final long elapsedMinutes;

    @JsonProperty("isLongPending")
    private final boolean longPending;
}
