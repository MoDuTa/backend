package com.moduta.simulator.api.ops.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-02 단말 공통 설정 입력 요청의 서명 공개키 하나. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SignKeyRequest {

    @NotNull
    private @Nullable String signKeyId;

    @NotNull
    private @Nullable String signPublicKey;
}
