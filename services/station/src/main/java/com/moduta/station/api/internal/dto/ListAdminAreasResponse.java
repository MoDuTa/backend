package com.moduta.station.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-STN-11 사본 대조용 조회. API-STN-18 관할 코드 조합 한 쌍. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListAdminAreasResponse {
    private final String districtCode;
    private final String adminDongCode;
    private final String districtName;
    private final String adminDongName;

    @JsonProperty("isActive")
    private final boolean active;
}
