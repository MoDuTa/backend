package com.moduta.report.application.recovery.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-06 API-RPT-14 회수 배정 전 단건 검증 결과. */
@Getter
@Builder
public class RecoveryEligibilityResult {

    private final String reportId;
    private final boolean eligible;
    private final @Nullable RecoveryIneligibleReason ineligibleReason;
    private final @Nullable String bikeNo;
    private final @Nullable String contentSummary;
    private final @Nullable ReportStatus status;
    private final @Nullable DecisionKind finalDecision;
}
