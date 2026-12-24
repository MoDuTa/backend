package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 상세 결과. */
@Getter
@Builder
public class AdminReportDetailResult {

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
    private final long version;
    private final String reporterId;
    private final boolean ridingAtReport;
    private final boolean lossInUse;
    private final @Nullable String content;
    private final @Nullable BigDecimal locationLat;
    private final @Nullable BigDecimal locationLng;
    private final @Nullable String lockedStationId;
    private final @Nullable String rentalId;
    private final @Nullable String rentRequestId;
    private final @Nullable UnlockTarget unlockTarget;
    private final @Nullable String intakeResult;
    private final boolean theftHold;
    private final @Nullable Instant holdReleasedAt;
    private final @Nullable String publicReply;
    private final @Nullable Instant repliedAt;
    private final List<AdminDecisionResult> decisions;
    private final @Nullable AdminClosureResult closure;
}
