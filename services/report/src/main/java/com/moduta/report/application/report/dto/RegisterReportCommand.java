package com.moduta.report.application.report.dto;

import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import com.moduta.report.domain.report.UnlockTarget;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-01 시민 신고 등록 입력. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public final class RegisterReportCommand {

    private final String reporterId;
    private final @Nullable String sessionType;
    private final String requestKey;
    private final ReportType reportType;
    private final @Nullable ReportSubType subType;
    private final @Nullable UnlockTarget unlockTarget;
    private final @Nullable String rentRequestId;
    private final @Nullable String rentalId;
    private final @Nullable String bikeNo;
    private final @Nullable String content;
    private final @Nullable BigDecimal locationLat;
    private final @Nullable BigDecimal locationLng;
    private final @Nullable String lockedStationId;
    private final @Nullable String sessionEndEvidence;
}
