package com.moduta.report.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-05·09 관리자·중앙 MASTER 신고 상세 응답. */
@Getter
@Builder
public class AdminReportDetailResponse {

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

    private final long version;
    private final String reporterId;

    @JsonProperty("isRidingAtReport")
    private final boolean ridingAtReport;

    @JsonProperty("isLossInUse")
    private final boolean lossInUse;

    private final @Nullable String content;
    private final @Nullable BigDecimal locationLat;
    private final @Nullable BigDecimal locationLng;
    private final @Nullable String lockedStationId;
    private final @Nullable String rentalId;
    private final @Nullable String rentRequestId;
    private final @Nullable UnlockTarget unlockTarget;
    private final @Nullable String intakeResult;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    private final @Nullable OffsetDateTime holdReleasedAt;
    private final @Nullable String publicReply;
    private final @Nullable OffsetDateTime repliedAt;
    private final List<AdminDecisionResponse> decisions;
    private final @Nullable AdminClosureResponse closure;
}
