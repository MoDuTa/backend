package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-08 가상 비콘 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BeaconResponse {
    private final String beaconId;
    private final String tenantId;
    private final String stationId;
    private final String status;
    private final List<AnomalyResponse> anomalies;
}
