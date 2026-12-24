package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.CloseReason;
import com.moduta.report.domain.report.IntakeStatus;
import com.moduta.report.domain.report.ReportStatus;
import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-04 내 신고 상세 결과. 관리자 내부 메모는 포함하지 않는다(R-RPT-05). */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class MyReportDetailResult {

    private final String reportId;
    private final String tenantId;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable String bikeNo;
    private final ReportStatus status;
    private final IntakeStatus intakeStatus;
    private final boolean correctionPending;
    private final @Nullable CloseReason closeReason;
    private final boolean hasReply;
    private final Instant receivedAt;
    private final @Nullable String content;
    private final @Nullable BigDecimal locationLat;
    private final @Nullable BigDecimal locationLng;
    private final @Nullable String rentalId;
    private final @Nullable String publicReply;
    private final @Nullable Instant repliedAt;
}
