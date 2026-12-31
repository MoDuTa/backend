package com.moduta.simulator.api.ops.dto;

import com.moduta.simulator.domain.anomaly.AnomalyTargetType;
import com.moduta.simulator.domain.anomaly.RequestedAnomaly;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-06 이상 재현 켜기·끄기 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SwitchAnomalyRequest {

    @NotNull
    private @Nullable AnomalyTargetType targetType;

    @Size(min = 1, max = 100)
    private @Nullable List<@NotNull @Size(min = 1, max = 40) String> targetIds;

    @NotNull
    private @Nullable RequestedAnomaly anomalyType;

    @NotNull
    private @Nullable Boolean enabled;
}
