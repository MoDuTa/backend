package com.moduta.simulator.api.ops.dto;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-03·04 놓지 못한 자전거. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PlacementFailureResponse {
    private final String bikeNo;
    private final String reason;
}
