package com.moduta.simulator.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-05 시뮬레이터 상태 조회. 가상 비콘 하나. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BeaconResult {
    private final String beaconId;
    private final String tenantId;
    private final String stationId;
    private final String status;
    private final List<AnomalyResult> anomalies;
}
