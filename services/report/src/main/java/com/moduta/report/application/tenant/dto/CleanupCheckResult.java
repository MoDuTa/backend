package com.moduta.report.application.tenant.dto;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-RPT-08 API-RPT-15 운영 종료 정리 확인 결과. */
@Getter
@Builder
public class CleanupCheckResult {

    private final String tenantId;
    private final @Nullable Long appliedNo;
    private final boolean endReflected;
    private final long openReportCount;
    private final long pendingIntakeCount;
}
