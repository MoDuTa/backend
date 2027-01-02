package com.moduta.rental.central.infra.client.rental.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-RNT-46 응답. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RecoveryResendClientResponse {
    private @Nullable String result;
}
