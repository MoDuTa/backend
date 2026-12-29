package com.moduta.mileage.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-15 적립 대조의 마감 결과 조회 응답. */
@Getter
@Builder
public class EarnReconScopeResponse {

    private final String tenantId;

    @JsonProperty("isCompleted")
    private final boolean isCompleted;

    private final @Nullable String scopeStatus;
    private final @Nullable LocalDate closingDate;
    private final @Nullable LocalDate lastDoneDate;
    private final int pendingCount;
    private final int noResponseDays;
    private final @Nullable OffsetDateTime closedAt;
}
