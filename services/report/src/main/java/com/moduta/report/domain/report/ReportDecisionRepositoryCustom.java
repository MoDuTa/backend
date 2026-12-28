package com.moduta.report.domain.report;

import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-RPT-03·09 처리 결정 조건부 상태 전이 및 미확정 결정 조회 확장. */
public interface ReportDecisionRepositoryCustom {

    int acceptDecisionIfPending(
            String decisionId,
            String rentalResult,
            @Nullable String resultDetail,
            ReportStatus statusAfter,
            int checkDelta,
            Instant resolvedAt);

    int rejectDecisionIfPending(
            String decisionId,
            @Nullable String rentalResult,
            String rejectCode,
            @Nullable String resultDetail,
            int checkDelta,
            Instant resolvedAt);

    int incrementCheckCountIfPending(String decisionId, int checkDelta);

    List<String> findPendingDecisionIdsOlderThan(Instant cutoff10m);
}
