package com.moduta.simulator.api.me.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-13 허가 토큰 전달 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SendPermitTokenRequest {

    @Valid
    @NotNull
    private @Nullable SignedValueRequest permitToken;
}
