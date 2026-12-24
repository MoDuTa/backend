package com.moduta.report.application.report.dto;

import com.moduta.common.core.user.UserRole;
import com.moduta.report.domain.report.DecisionKind;
import com.moduta.report.domain.report.DecisionStatus;
import com.moduta.report.domain.report.HandlingMethod;
import com.moduta.report.domain.report.SiteResult;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-02 관리자·중앙 MASTER 신고 상세의 결정 이력 항목. */
@Getter
@Builder
public class AdminDecisionResult {

    private final String decisionId;
    private final DecisionKind decision;
    private final DecisionStatus decisionStatus;
    private final @Nullable HandlingMethod handlingMethod;
    private final @Nullable String returnStationId;
    private final @Nullable SiteResult siteResult;
    private final @Nullable Instant siteCheckedAt;
    private final @Nullable String siteStationId;
    private final @Nullable String memo;
    private final String actorId;
    private final UserRole actorRole;
    private final Instant decidedAt;
    private final @Nullable String rentalResult;
    private final @Nullable String rejectCode;
    private final @Nullable String resultDetail;
}
