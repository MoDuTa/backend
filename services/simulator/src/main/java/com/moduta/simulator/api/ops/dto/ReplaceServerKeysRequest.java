package com.moduta.simulator.api.ops.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-SIM-02 단말 공통 설정 입력 요청. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ReplaceServerKeysRequest {

    @NotNull
    @Pattern(regexp = "[0-9]{3}")
    private @Nullable String tenantId;

    @NotNull
    @Size(min = 1, max = 5)
    private @Nullable List<@NotNull @Valid SignKeyRequest> signKeys;

    @NotNull
    private @Nullable String sealPublicKey;
}
