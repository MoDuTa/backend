package com.moduta.report.application.decision.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.ReportStatus;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-03 신고 처리 결정 결과. */
@Getter
@Builder
public class DecideReportResult {

    private final String reportId;
    private final ReportStatus status;
    private final long version;
    private final @Nullable DecisionKind finalDecision;
    private final String decisionId;
    private final DecisionStatus decisionStatus;
    private final @Nullable String rentalResult;
    private final @Nullable String rejectCode;
    private final @Nullable String resultDetail;
    private final @Nullable String publicReply;
    private final @Nullable Instant repliedAt;
    private final Instant decidedAt;
}
