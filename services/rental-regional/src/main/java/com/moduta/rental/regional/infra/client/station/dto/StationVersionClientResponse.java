package com.moduta.rental.regional.infra.client.station.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-STN-15 응답 한 줄 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class StationVersionClientResponse {
    private @Nullable String stationId;
    private @Nullable Long stationVersion;
}
