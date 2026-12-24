package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-09 준비 상태 조회 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class GetReadinessResponse {
    private final int waitingDeviceCount;
    private final int waitingPendingEventCount;
    private final int linkedDeviceCount;
    private final List<ServerKeyResponse> serverKeys;
    private final List<AnomalyResponse> pgAnomalies;
    private final List<CopySyncResponse> copySyncs;
}
