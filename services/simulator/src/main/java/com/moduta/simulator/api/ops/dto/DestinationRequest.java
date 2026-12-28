package com.moduta.simulator.api.ops.dto;

import com.moduta.simulator.domain.device.DestinationType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-05의 도착 위치. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DestinationRequest {

    @NotNull
    private @Nullable DestinationType type;

    @Size(min = 1, max = 40)
    private @Nullable String stationId;

    @DecimalMin("-90")
    @DecimalMax("90")
    private @Nullable Double latitude;

    @DecimalMin("-180")
    @DecimalMax("180")
    private @Nullable Double longitude;
}
