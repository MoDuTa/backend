package com.moduta.simulator.application.device.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** F-SIM-04 이상 재현의 결과. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchAnomalyResult {
    private final List<AnomalyTargetResult> results;
    /** 요청한 대상들에 지금 켜져 있는 재현 전체 */
    private final List<ActiveAnomalyResult> activeAnomalies;
}
