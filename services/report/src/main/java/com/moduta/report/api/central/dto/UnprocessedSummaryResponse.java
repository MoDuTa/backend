package com.moduta.report.api.central.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;

/** API-RPT-12 미처리·장기 미처리 신고 집계 응답. */
@Getter
@Builder
public class UnprocessedSummaryResponse {

    private final String tenantId;
    private final long receivedCount;
    private final long inProgressCount;
    private final long longPendingCount;
    private final OffsetDateTime countedAt;
}
