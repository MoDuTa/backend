package com.moduta.report.api.me.dto;

import com.moduta.report.domain.report.ReportSubType;
import com.moduta.report.domain.report.ReportType;
import com.moduta.report.domain.report.UnlockTarget;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-RPT-01 시민 신고 등록 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RegisterReportRequest {

    @NotNull
    @SuppressWarnings("NullAway.Init")
    private ReportType reportType;

    private @Nullable ReportSubType subType;
    private @Nullable UnlockTarget unlockTarget;
    private @Nullable String rentRequestId;
    private @Nullable String rentalId;
    private @Nullable String bikeNo;
    private @Nullable String content;
    private @Nullable BigDecimal locationLat;
    private @Nullable BigDecimal locationLng;
    private @Nullable String lockedStationId;
    private @Nullable JsonNode sessionEndEvidence;
}
