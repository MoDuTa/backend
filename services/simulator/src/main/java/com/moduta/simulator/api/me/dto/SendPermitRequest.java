package com.moduta.simulator.api.me.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-14 허가값 전달 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SendPermitRequest {

    @Valid
    @NotNull
    private @Nullable SignedValueRequest permit;
}
