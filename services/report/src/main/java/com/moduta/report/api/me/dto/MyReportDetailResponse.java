package com.moduta.report.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-03 내 신고 상세 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MyReportDetailResponse {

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
    private final @Nullable String content;
    private final @Nullable BigDecimal locationLat;
    private final @Nullable BigDecimal locationLng;
    private final @Nullable String rentalId;
    private final @Nullable String publicReply;
    private final @Nullable OffsetDateTime repliedAt;
}
