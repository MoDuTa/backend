package com.moduta.report.application.summary.dto;

import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/** F-RPT-05 지자체별 미처리·장기 미처리 신고 집계 결과. */
@Getter
@Builder
public class UnprocessedSummaryResult {

    private final String tenantId;
    private final long receivedCount;
    private final long inProgressCount;
    private final long longPendingCount;
    private final Instant countedAt;
}
