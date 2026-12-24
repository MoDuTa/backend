package com.moduta.report.api.me.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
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

/** API-RPT-01 시민 신고 등록 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class RegisterReportResponse {

    private final String reportId;
    private final String tenantId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final ReportStatus status;
    private final IntakeStatus intakeStatus;
    private final @Nullable String intakeResult;

    @JsonProperty("isTheftHold")
    private final boolean theftHold;

    private final @Nullable String rentalId;
    private final @Nullable String rentRequestId;
    private final @Nullable String bikeNo;
    private final OffsetDateTime receivedAt;
}
