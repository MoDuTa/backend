package com.moduta.mileage.api.publicapi.dto;

import java.time.OffsetDateTime;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-MIL-07 대여소별 마일리지 대상 조회 응답 항목. */
@Getter
@Builder
public class StationTargetResponse {

    private final String stationId;
    private final String targetType;
    private final int expectedRent;
    private final int expectedReturn;
    private final @Nullable OffsetDateTime validFrom;
    private final @Nullable OffsetDateTime validTo;
    private final @Nullable OffsetDateTime decidedAt;
}
