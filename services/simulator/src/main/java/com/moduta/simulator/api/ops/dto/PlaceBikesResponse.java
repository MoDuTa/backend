package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-03 자전거 목록 놓기 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlaceBikesResponse {
    private final int placedCount;
    private final List<PlacementFailureResponse> failures;
}
