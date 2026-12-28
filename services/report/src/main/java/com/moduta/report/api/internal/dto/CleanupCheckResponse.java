package com.moduta.report.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RPT-15 운영 종료 정리 확인 응답. */
@Getter
@Builder
public class CleanupCheckResponse {

    private final String tenantId;
    private final @Nullable Long appliedNo;

    @JsonProperty("isEndReflected")
    private final boolean endReflected;

    private final long openReportCount;
    private final long pendingIntakeCount;
}
