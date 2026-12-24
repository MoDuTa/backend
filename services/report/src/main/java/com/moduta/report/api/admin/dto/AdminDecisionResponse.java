package com.moduta.report.api.admin.dto;

import com.moduta.common.core.user.UserRole;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.SiteResult;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** API-RPT-05·09 관리자·중앙 MASTER 신고 상세의 결정 이력 항목 응답. */
@Getter
@Builder
public class AdminDecisionResponse {

    private final String decisionId;
    private final DecisionKind decision;
    private final DecisionStatus decisionStatus;
    private final @Nullable HandlingMethod handlingMethod;
    private final @Nullable String returnStationId;
    private final @Nullable SiteResult siteResult;
    private final @Nullable OffsetDateTime siteCheckedAt;
    private final @Nullable String siteStationId;
    private final @Nullable String memo;
    private final String actorId;
    private final UserRole actorRole;
    private final OffsetDateTime decidedAt;
    private final @Nullable String rentalResult;
    private final @Nullable String rejectCode;
    private final @Nullable JsonNode resultDetail;
}
