package com.moduta.station.application.station.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class RegisterStationResult {
    private final String stationId;
    private final String status;
    private final long stationVersion;
}
