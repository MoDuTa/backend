package com.moduta.simulator.api.me.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** rental이 서명한 값. 앱이 받은 두 문자열을 바꾸지 않고 보낸다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignedValueRequest {

    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    private @Nullable String signature;
}
