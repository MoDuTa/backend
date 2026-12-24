package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-04 지자체 일괄 놓기 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlaceTenantBikesResponse {
    private final int placedCount;
    private final int stationCount;
    private final int remainingCount;
    private final List<PlacementFailureResponse> failures;
}
