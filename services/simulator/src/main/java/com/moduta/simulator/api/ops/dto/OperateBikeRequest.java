package com.moduta.simulator.api.ops.dto;

import com.moduta.simulator.domain.device.BikeOperation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-05 가상 자전거 옮기기·잠그기 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OperateBikeRequest {

    @NotNull
    private @Nullable BikeOperation operation;

    @Valid
    private @Nullable DestinationRequest destination;

    @Min(0)
    @Max(86_400)
    private @Nullable Integer travelSeconds;
}
