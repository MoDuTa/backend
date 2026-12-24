package com.moduta.simulator.api.ops.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-04 지자체 일괄 놓기 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PlaceTenantBikesRequest {

    @NotNull
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;
}
