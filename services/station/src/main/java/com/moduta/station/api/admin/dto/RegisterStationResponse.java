package com.moduta.station.api.admin.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RegisterStationResponse {
    private final String stationId;
    private final String status;
    private final long stationVersion;
}
