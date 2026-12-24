package com.moduta.report.application.recovery.dto;

import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-06 API-RPT-13 회수 필요 신고 목록 항목. */
@Getter
@Builder
public class RecoveryTargetResult {

    private final String reportId;
    private final String bikeNo;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final String contentSummary;
    private final Instant receivedAt;
}
