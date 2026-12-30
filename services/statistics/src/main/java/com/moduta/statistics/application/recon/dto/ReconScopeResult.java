package com.moduta.statistics.application.recon.dto;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STT-04 E3(API-STT-03) 지자체 대조 마감 결과 조회 결과. */
@Getter
@Builder
public class ReconScopeResult {

    private final String tenantId;
    private final boolean allCompleted;
    private final List<SourceReconScopeResult> sources;

    @Getter
    @Builder
    public static class SourceReconScopeResult {
        private final String sourceService;
        private final String scopeStatus;
        private final @Nullable LocalDate closingDate;
        private final @Nullable LocalDate lastDoneDate;
        private final int pendingCount;
        private final @Nullable OffsetDateTime closedAt;
    }
}
