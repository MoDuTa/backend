package com.moduta.rental.regional.api.device.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 단말이 서명한 사건 하나(API 명세서 1.3) */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignedValueRequest {

    @NotBlank
    private @Nullable String signedPayload;

    @NotBlank
    private @Nullable String signature;
}
