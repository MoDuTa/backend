package com.moduta.report.api.admin.dto;

import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.SiteResult;
import jakarta.validation.constraints.NotNull;
import java.time.OffsetDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RPT-06·10 처리 결정 요청. */
@Getter
@NoArgsConstructor
@SuppressWarnings("NullAway.Init")
public class DecideReportRequest {

    @NotNull
    private Long version;

    @NotNull
    private DecisionKind decision;

    private @Nullable HandlingMethod handlingMethod;
    private @Nullable String returnStationId;
    private @Nullable SiteResult siteResult;
    private @Nullable OffsetDateTime siteCheckedAt;
    private @Nullable String siteStationId;
    private @Nullable String memo;
    private @Nullable String publicReply;
}
