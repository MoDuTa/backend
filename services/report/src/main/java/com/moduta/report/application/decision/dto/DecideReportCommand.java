package com.moduta.report.application.decision.dto;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.user.UserRole;
import com.moduta.report.application.report.AdminAccessScope;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.SiteResult;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-03 신고 처리 결정 입력. */
@Getter
@Builder
public class DecideReportCommand {

    private final AdminAccessScope scope;
    private final String actorId;
    private final UserRole actorRole;
    private final @Nullable TenantId actorTenantId;
    private final String requestId;
    private final String reportId;
    private final long version;
    private final DecisionKind decision;
    private final @Nullable HandlingMethod handlingMethod;
    private final @Nullable String returnStationId;
    private final @Nullable SiteResult siteResult;
    private final @Nullable Instant siteCheckedAt;
    private final @Nullable String siteStationId;
    private final @Nullable String memo;
    private final @Nullable String publicReply;
}
