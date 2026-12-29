package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-43 정리 전 남은 대여 수 조회 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CountRemainingRentalsResponse {
    private final String tenantId;
    private final @Nullable Long appliedNo;

    @JsonProperty("isEndReflected")
    private final boolean endReflected;

    /** 반영 전이면 null이다. */
    private final @Nullable Integer remainingCount;

    private final OffsetDateTime countedAt;
}
