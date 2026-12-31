package com.moduta.simulator.api.ops.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-SIM-06 이상 재현 켜기·끄기 응답. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchAnomalyResponse {
    private final List<AnomalyTargetResponse> results;
    private final List<ActiveAnomalyResponse> activeAnomalies;
}
