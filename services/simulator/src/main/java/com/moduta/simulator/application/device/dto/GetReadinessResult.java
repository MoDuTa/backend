package com.moduta.simulator.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-05 시뮬레이터 상태 조회. 시연 준비 상태. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetReadinessResult {
    private final int waitingDeviceCount;
    private final int waitingPendingEventCount;
    private final int linkedDeviceCount;
    private final List<ServerKeyResult> serverKeys;
    private final List<AnomalyResult> pgAnomalies;
    private final List<CopySyncResult> copySyncs;
}
