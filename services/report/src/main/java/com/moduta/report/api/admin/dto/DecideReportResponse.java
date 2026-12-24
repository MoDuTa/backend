package com.moduta.report.api.admin.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.ReportStatus;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-RPT-06·10 처리 결정 응답. */
@Getter
@Builder
public class DecideReportResponse {

    private final String reportId;
    private final ReportStatus status;
    private final long version;
    private final @Nullable DecisionKind finalDecision;
    private final String decisionId;
    private final DecisionStatus decisionStatus;
    private final @Nullable String rentalResult;
    private final @Nullable String rejectCode;
    private final @Nullable JsonNode resultDetail;
    private final @Nullable String publicReply;
    private final @Nullable OffsetDateTime repliedAt;
    private final OffsetDateTime decidedAt;
}
