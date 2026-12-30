package com.moduta.statistics.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-STT-03 일일 대조의 마감 결과 조회 응답 DTO. */
@Getter
@Builder
public class ReconScopeResponse {

    private final String tenantId;

    @JsonProperty("isAllCompleted")
    private final boolean allCompleted;

    private final List<SourceReconScopeResponse> sources;

    @Getter
    @Builder
    public static class SourceReconScopeResponse {
        private final String sourceService;
        private final String scopeStatus;
        private final @Nullable LocalDate closingDate;
        private final @Nullable LocalDate lastDoneDate;
        private final int pendingCount;
        private final @Nullable OffsetDateTime closedAt;
    }
}
