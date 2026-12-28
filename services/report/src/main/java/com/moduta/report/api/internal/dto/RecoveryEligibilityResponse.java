package com.moduta.report.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.report.application.recovery.dto.RecoveryIneligibleReason;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-14 회수 배정 전 단건 검증 응답. */
@Getter
@Builder
public class RecoveryEligibilityResponse {

    private final String reportId;

    @JsonProperty("isEligible")
    private final boolean eligible;

    private final @Nullable RecoveryIneligibleReason ineligibleReason;
    private final @Nullable String bikeNo;
    private final @Nullable String contentSummary;
    private final @Nullable ReportStatus status;
    private final @Nullable DecisionKind finalDecision;
}
