package com.moduta.simulator.api.me.dto;

import com.moduta.simulator.domain.device.SessionRequestType;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-15 세션 키 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SendSessionRequestRequest {

    @NotNull
    private @Nullable SessionRequestType requestType;

    @NotNull
    @Size(min = 40, max = 40)
    private @Nullable String rentalId;

    @NotNull
    @Size(min = 64, max = 64)
    private @Nullable String proof;
}
