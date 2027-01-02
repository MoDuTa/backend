package com.moduta.rental.regional.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** API-RNT-40 날짜별 종료 대여 건수 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CountDailyRentalsResponse {
    private final String tenantId;
    private final OffsetDateTime baseAt;
    private final List<DailyCountResponse> items;

    @JsonProperty("isReconClosed")
    private final boolean reconClosed;

    private final @Nullable LocalDate reconClosedDate;
}
