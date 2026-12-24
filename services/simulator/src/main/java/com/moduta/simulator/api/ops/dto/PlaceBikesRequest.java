package com.moduta.simulator.api.ops.dto;

import com.moduta.simulator.domain.device.PlaceType;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-03 자전거 목록 놓기 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlaceBikesRequest {

    @NotNull
    @Size(min = 1, max = 500)
    private @Nullable List<@NotNull @Pattern(regexp = "[0-9]{3}-[0-9]{6}") String> bikeNos;

    @NotNull
    private @Nullable PlaceType placeType;

    @Size(min = 1, max = 40)
    private @Nullable String stationId;

    @DecimalMin("-90")
    @DecimalMax("90")
    private @Nullable Double latitude;

    @DecimalMin("-180")
    @DecimalMax("180")
    private @Nullable Double longitude;
}
