package com.moduta.report.api.internal.dto;

import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-13 회수 필요 신고 목록 항목 응답. */
@Getter
@Builder
public class RecoveryTargetResponse {

    private final String reportId;
    private final String bikeNo;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final String contentSummary;
    private final OffsetDateTime receivedAt;
}
