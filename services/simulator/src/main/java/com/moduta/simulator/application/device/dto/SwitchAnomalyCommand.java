package com.moduta.simulator.application.device.dto;

import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-SIM-04 이상 재현. 대상과 켜거나 끌 재현. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SwitchAnomalyCommand {
    private final String operatorId;
    private final AnomalyTargetType targetType;
    /** 결제 시뮬레이터면 null */
    private final @Nullable List<String> targetIds;

    private final RequestedAnomaly anomalyType;
    private final boolean isEnabled;
}
