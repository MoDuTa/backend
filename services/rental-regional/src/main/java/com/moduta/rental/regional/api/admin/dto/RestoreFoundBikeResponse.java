package com.moduta.rental.regional.api.admin.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-RNT-22 발견 처리 응답 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RestoreFoundBikeResponse {
    private final String bikeNo;
    private final String usageStatus;
    private final String currentStationId;

    @JsonProperty("isLongUnrecovered")
    private final boolean longUnrecovered;
}
